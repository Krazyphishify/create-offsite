package dev.krazyphish.offsite;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.Create;
import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour;
import com.simibubi.create.content.logistics.packagerLink.LogisticsManager;
import com.simibubi.create.content.logistics.packagerLink.LogisticsNetwork;
import com.simibubi.create.content.redstone.link.LinkBehaviour;
import com.simibubi.create.content.redstone.link.RedstoneLinkNetworkHandler.Frequency;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;

import dev.krazyphish.offsite.OffsiteData.StockView;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** The actual features. Main thread only, except {@link #pairing}. */
public class OffsiteService {
	public static final int MAX_NAME_LENGTH = 32;

	public enum AddResult {
		SWITCH, STOCK, NOTHING_THERE, NO_FREQUENCY, LOCKED, NAME_TAKEN, BAD_NAME
	}

	public final MinecraftServer server;
	public final Pairing<GameProfile> pairing = new Pairing<>(System::currentTimeMillis);
	private final OffsiteData data;

	public OffsiteService(MinecraftServer server) {
		this.server = server;
		this.data = OffsiteData.get(server);
	}

	public boolean mayUse(GameProfile player) {
		return !OffsiteConfig.OPERATORS_ONLY.get() || server.getProfilePermissions(player) >= 2;
	}

	// Phones

	/** Swaps a code for a login token, or null if the code is no good. */
	public String linkPhone(String code) {
		GameProfile player = pairing.redeem(code);
		if (player == null)
			return null;
		String token = Pairing.newToken();
		data.phones.put(Pairing.hash(token), player);
		data.setDirty();
		return token;
	}

	public GameProfile phoneOwner(String token) {
		return data.phones.get(Pairing.hash(token));
	}

	public void unlinkPhone(String token) {
		data.phones.remove(Pairing.hash(token));
		data.setDirty();
	}

	public int unlinkAllPhones(UUID player) {
		int before = data.phones.size();
		data.phones.values().removeIf(p -> p.getId().equals(player));
		data.setDirty();
		return before - data.phones.size();
	}

	// Setting up

	public AddResult add(UUID owner, ServerLevel level, BlockPos pos, String rawName) {
		String name = rawName.strip();
		if (name.isEmpty() || name.length() > MAX_NAME_LENGTH)
			return AddResult.BAD_NAME;
		if (names(owner).anyMatch(name::equalsIgnoreCase))
			return AddResult.NAME_TAKEN;

		LinkBehaviour link = BlockEntityBehaviour.get(level, pos, LinkBehaviour.TYPE);
		if (link != null) {
			Couple<Frequency> key = link.getNetworkKey();
			// Every untuned link shares this channel, so a switch on it would trip all of them.
			if (key.getFirst().getStack().isEmpty() && key.getSecond().getStack().isEmpty())
				return AddResult.NO_FREQUENCY;
			PhoneSwitch added = new PhoneSwitch(UUID.randomUUID(), owner, name, GlobalPos.of(level.dimension(), pos),
				key, false);
			data.switches.add(added);
			data.setDirty();
			Create.REDSTONE_LINK_NETWORK_HANDLER.addToNetwork(level, added);
			return AddResult.SWITCH;
		}

		LogisticallyLinkedBehaviour stock = BlockEntityBehaviour.get(level, pos, LogisticallyLinkedBehaviour.TYPE);
		if (stock == null)
			return AddResult.NOTHING_THERE;
		if (lockedFor(owner, Create.LOGISTICS.logisticsNetworks.get(stock.freqId)))
			return AddResult.LOCKED;
		data.stocks.add(new StockView(UUID.randomUUID(), owner, name, stock.freqId));
		data.setDirty();
		return AddResult.STOCK;
	}

	public boolean remove(UUID owner, String name) {
		Optional<PhoneSwitch> found = switches(owner).filter(s -> s.name.equalsIgnoreCase(name)).findFirst();
		if (found.isPresent()) {
			PhoneSwitch removed = found.get();
			data.switches.remove(removed);
			data.setDirty();
			removed.markRemoved();
			ServerLevel level = server.getLevel(removed.pos.dimension());
			if (level != null)
				Create.REDSTONE_LINK_NETWORK_HANDLER.removeFromNetwork(level, removed);
			return true;
		}
		boolean gone = data.stocks.removeIf(s -> s.owner().equals(owner) && s.name().equalsIgnoreCase(name));
		if (gone)
			data.setDirty();
		return gone;
	}

	public Stream<String> names(UUID owner) {
		return Stream.concat(switches(owner).map(s -> s.name), stocks(owner).map(StockView::name));
	}

	private Stream<PhoneSwitch> switches(UUID owner) {
		return data.switches.stream().filter(s -> s.owner.equals(owner));
	}

	private Stream<StockView> stocks(UUID owner) {
		return data.stocks.stream().filter(s -> s.owner().equals(owner));
	}

	// Switches

	void attachSwitches(ServerLevel level) {
		for (PhoneSwitch s : data.switches)
			if (s.pos.dimension().equals(level.dimension()))
				Create.REDSTONE_LINK_NETWORK_HANDLER.addToNetwork(level, s);
	}

	/** False if this player has no such switch. */
	public boolean setSwitch(UUID owner, UUID id, boolean on) {
		Optional<PhoneSwitch> found = switches(owner).filter(s -> s.id.equals(id)).findFirst();
		if (found.isEmpty())
			return false;
		PhoneSwitch target = found.get();
		target.setOn(on);
		data.setDirty();
		ServerLevel level = server.getLevel(target.pos.dimension());
		if (level != null)
			Create.REDSTONE_LINK_NETWORK_HANDLER.updateNetworkOf(level, target);
		return true;
	}

	// What the phone sees

	public JsonObject state(GameProfile player) {
		JsonArray switches = new JsonArray();
		switches(player.getId()).forEach(s -> {
			ServerLevel level = server.getLevel(s.pos.dimension());
			JsonObject json = new JsonObject();
			json.addProperty("id", s.id.toString());
			json.addProperty("name", s.name);
			json.addProperty("on", s.isOn());
			json.addProperty("loaded", level != null && level.isLoaded(s.pos.pos()));
			switches.add(json);
		});
		JsonArray stocks = new JsonArray();
		stocks(player.getId()).forEach(s -> {
			JsonObject json = new JsonObject();
			json.addProperty("id", s.id().toString());
			json.addProperty("name", s.name());
			stocks.add(json);
		});
		JsonObject json = new JsonObject();
		json.addProperty("player", player.getName());
		json.add("switches", switches);
		json.add("stocks", stocks);
		return json;
	}

	/** Null if this player has no such stock list. */
	public JsonObject stock(UUID owner, UUID id) {
		Optional<StockView> found = stocks(owner).filter(s -> s.id().equals(id)).findFirst();
		if (found.isEmpty())
			return null;
		UUID networkId = found.get().network();
		LogisticsNetwork network = Create.LOGISTICS.logisticsNetworks.get(networkId);

		JsonObject json = new JsonObject();
		JsonArray items = new JsonArray();
		json.add("items", items);
		if (network == null) {
			json.addProperty("status", "missing");
			return json;
		}
		if (lockedFor(owner, network)) {
			json.addProperty("status", "locked");
			return json;
		}
		json.addProperty("status", "ok");
		json.addProperty("links", network.totalLinks.size());
		json.addProperty("unloadedLinks", Create.LOGISTICS.getUnloadedLinkCount(networkId));
		// Not getStacksByCount: that caches a sorted list inside a summary Create still shares with others.
		List<BigItemStack> stacks = LogisticsManager.getSummaryOfNetwork(networkId, false).getStacks();
		for (BigItemStack stack : stacks) {
			JsonObject item = new JsonObject();
			item.addProperty("name", stack.stack.getHoverName().getString());
			item.addProperty("count", stack.count);
			item.addProperty("endless", stack.isInfinite());
			items.add(item);
		}
		return json;
	}

	/** Same rule as Create's own mayInteract, which needs the player to be online. */
	private static boolean lockedFor(UUID player, LogisticsNetwork network) {
		return network != null && network.locked && network.owner != null && !network.owner.equals(player);
	}
}
