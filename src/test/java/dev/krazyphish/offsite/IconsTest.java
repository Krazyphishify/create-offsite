package dev.krazyphish.offsite;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.krazyphish.offsite.Icons.Wanted;

class IconsTest {
	private static final UUID ALICE = new UUID(0, 1);
	private static final UUID BOB = new UUID(0, 2);

	@TempDir
	Path folder;
	private final AtomicLong now = new AtomicLong(1_000_000);
	private Icons<String> icons;

	@BeforeEach
	void setUp() {
		icons = new Icons<>(folder, now::get);
	}

	private static byte[] png(int width, int height, int length) {
		return ByteBuffer.allocate(length).put(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'})
			.putInt(13).put("IHDR".getBytes()).putInt(width).putInt(height).array();
	}

	private static final byte[] GOOD = png(64, 64, 100);

	@Test
	void asksOnceThenServesOnlyToThatPlayer() {
		assertFalse(icons.want(ALICE, "a", "apple"));
		assertEquals(List.of(new Wanted<>("a", "apple")), icons.nextBatch(ALICE));
		assertEquals(List.of(), icons.nextBatch(BOB));
		assertFalse(icons.accept(BOB, "a", GOOD));
		assertTrue(icons.accept(ALICE, "a", GOOD));
		assertArrayEquals(GOOD, icons.get(ALICE, "a"));
		assertNull(icons.get(BOB, "a"));
		assertTrue(icons.want(ALICE, "a", "apple"));
		assertEquals(List.of(), icons.nextBatch(ALICE));
	}

	@Test
	void refusesPicturesNobodyAskedFor() {
		icons.want(ALICE, "a", "apple");
		assertFalse(icons.accept(ALICE, "a", GOOD), "wanted, but not asked for yet");
		icons.nextBatch(ALICE);
		assertFalse(icons.accept(ALICE, "../../evil", GOOD));
		assertTrue(icons.accept(ALICE, "a", GOOD));
		assertFalse(icons.accept(ALICE, "a", png(64, 64, 200)), "already answered");
		assertArrayEquals(GOOD, icons.get(ALICE, "a"));
	}

	@Test
	void refusesAnythingButA64By64Png() {
		icons.want(ALICE, "a", "apple");
		icons.nextBatch(ALICE);
		byte[] html = GOOD.clone();
		html[0] = '<';
		for (byte[] bad : List.of(new byte[0], html, png(65, 64, 100), png(64, 63, 100), png(64, 64, Icons.MAX_BYTES + 1)))
			assertFalse(icons.accept(ALICE, "a", bad));
		assertNull(icons.get(ALICE, "a"));
		assertTrue(icons.accept(ALICE, "a", png(64, 64, Icons.MAX_BYTES)));
	}

	@Test
	void sendsBatchesAndGivesUpOnWhatIsNeverAnswered() {
		for (int i = 0; i <= Icons.BATCH; i++)
			icons.want(ALICE, "i" + i, "item");
		assertEquals(Icons.BATCH, icons.nextBatch(ALICE).size());
		now.addAndGet(Icons.RETRY_MS - 1);
		assertEquals(0, icons.nextBatch(ALICE).size());
		now.addAndGet(1);
		assertEquals(List.of(new Wanted<>("i" + Icons.BATCH, "item")), icons.nextBatch(ALICE));
		icons.want(ALICE, "i0", "item");
		now.addAndGet(Icons.RETRY_MS);
		assertEquals(List.of(), icons.nextBatch(ALICE));
	}

	@Test
	void picturesSurviveARestartAndAreRedrawnAfterRejoining() throws Exception {
		icons.want(ALICE, "a", "apple");
		icons.nextBatch(ALICE);
		icons.accept(ALICE, "a", GOOD);
		Files.write(folder.resolve(ALICE.toString()).resolve("junk.png"), new byte[] {1, 2, 3});

		Icons<String> restarted = new Icons<>(folder, now::get);
		assertArrayEquals(GOOD, restarted.get(ALICE, "a"));
		assertNull(restarted.get(ALICE, "junk"));

		icons.joined(ALICE);
		assertTrue(icons.want(ALICE, "a", "apple"), "the old one shows meanwhile");
		assertEquals(1, icons.nextBatch(ALICE).size());
	}

	@Test
	void stopsCollectingAtTheLimit() {
		for (int i = 0; i < Icons.MAX_PER_PLAYER + 5; i++)
			icons.want(ALICE, "i" + i, "item");
		int asked = 0;
		for (int batch; (batch = icons.nextBatch(ALICE).size()) > 0; now.addAndGet(Icons.RETRY_MS))
			asked += batch;
		assertEquals(Icons.MAX_PER_PLAYER, asked);
	}
}
