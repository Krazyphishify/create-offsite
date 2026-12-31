package dev.krazyphish.offsite;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Item pictures for the phone. A dedicated server has no textures, so each player's own game draws them.
 * Players only ever see pictures from their own game: nobody can slip one into somebody else's phone.
 *
 * @param <T> what the game needs to draw a picture
 */
public class Icons<T> {
	public static final int SIZE = 64;
	public static final int MAX_BYTES = 20_000;
	public static final int MAX_PER_PLAYER = 4000;
	public static final int BATCH = 32;
	static final long RETRY_MS = 15_000;

	private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};

	public record Wanted<T>(String id, T item) {}

	private class Player {
		final Map<String, byte[]> pictures = new HashMap<>();
		/** Drawn since this player last joined. Older pictures still show, but may be from another resource pack. */
		final Set<String> fresh = new HashSet<>();
		final Map<String, T> wanted = new LinkedHashMap<>();
		final Set<String> asked = new HashSet<>();
		long askedAt;
	}

	private final Path folder;
	private final LongSupplier clock;
	private final Map<UUID, Player> players = new HashMap<>();

	public Icons(Path folder, LongSupplier clock) {
		this.folder = folder;
		this.clock = clock;
	}

	/** Notes that this player's phone is showing the item. Returns whether there is a picture of it already. */
	public boolean want(UUID owner, String id, T item) {
		Player player = player(owner);
		boolean known = player.pictures.containsKey(id);
		if (!player.fresh.contains(id) && (known || player.pictures.size() + player.wanted.size() < MAX_PER_PLAYER))
			player.wanted.putIfAbsent(id, item);
		return known;
	}

	/** What to ask this player's game for next. Empty while it is still busy with the last batch. */
	public List<Wanted<T>> nextBatch(UUID owner) {
		Player player = player(owner);
		if (!player.asked.isEmpty() && clock.getAsLong() - player.askedAt < RETRY_MS)
			return List.of();
		// Anything it didn't answer can't be drawn. Don't ask again until the player rejoins.
		player.fresh.addAll(player.asked);
		player.asked.forEach(player.wanted::remove);
		player.asked.clear();

		List<Wanted<T>> batch = new ArrayList<>();
		for (Map.Entry<String, T> entry : player.wanted.entrySet()) {
			if (batch.size() == BATCH)
				break;
			batch.add(new Wanted<>(entry.getKey(), entry.getValue()));
			player.asked.add(entry.getKey());
		}
		player.askedAt = clock.getAsLong();
		return batch;
	}

	/** Takes a picture we asked for. False if we didn't, or if it isn't a picture of the right size. */
	public boolean accept(UUID owner, String id, byte[] png) {
		Player player = player(owner);
		if (!player.asked.contains(id) || !isIcon(png))
			return false;
		player.asked.remove(id);
		player.wanted.remove(id);
		player.fresh.add(id);
		player.pictures.put(id, png);
		try {
			Files.createDirectories(folder(owner));
			Files.write(folder(owner).resolve(id + ".png"), png);
		} catch (IOException e) {
			Offsite.LOGGER.warn("Could not save an item picture", e);
		}
		return true;
	}

	/** Null if there is none. */
	public byte[] get(UUID owner, String id) {
		return player(owner).pictures.get(id);
	}

	/** Has everything drawn again as it comes up, in case the player changed resource packs. */
	public void joined(UUID owner) {
		Player player = player(owner);
		player.fresh.clear();
		player.asked.clear();
	}

	static boolean isIcon(byte[] png) {
		if (png.length < PNG.length + 8 || png.length > MAX_BYTES)
			return false;
		for (int i = 0; i < PNG.length; i++)
			if (png[i] != PNG[i])
				return false;
		ByteBuffer size = ByteBuffer.wrap(png, PNG.length, 8);
		return size.getInt() == SIZE && size.getInt() == SIZE;
	}

	private Path folder(UUID owner) {
		return folder.resolve(owner.toString());
	}

	private Player player(UUID owner) {
		return players.computeIfAbsent(owner, o -> {
			Player player = new Player();
			if (!Files.isDirectory(folder(o)))
				return player;
			try (var files = Files.newDirectoryStream(folder(o), "*.png")) {
				for (Path file : files) {
					byte[] png = Files.readAllBytes(file);
					if (isIcon(png))
						player.pictures.put(file.getFileName().toString().replace(".png", ""), png);
				}
			} catch (IOException e) {
				Offsite.LOGGER.warn("Could not read saved item pictures", e);
			}
			return player;
		});
	}
}
