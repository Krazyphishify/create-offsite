package dev.krazyphish.offsite;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class PairingTest {
	private final AtomicLong now = new AtomicLong(1_000_000);
	private final Pairing<String> pairing = new Pairing<>(now::get);

	@Test
	void codeWorksOnceForItsOwner() {
		String a = pairing.issue("alice");
		String b = pairing.issue("bob");
		assertEquals("alice", pairing.redeem(a, "phone"));
		assertNull(pairing.redeem(a, "phone"));
		assertEquals("bob", pairing.redeem(b, "phone"));
	}

	@Test
	void codeExpiresExactlyAtFiveMinutes() {
		String early = pairing.issue("alice");
		now.addAndGet(Pairing.CODE_LIFETIME_MS - 1);
		assertEquals("alice", pairing.redeem(early, "phone"));
		String late = pairing.issue("alice");
		now.addAndGet(Pairing.CODE_LIFETIME_MS);
		assertNull(pairing.redeem(late, "phone"));
	}

	@Test
	void newCodeReplacesOnlyTheSameOwnersOldOne() {
		String bob = pairing.issue("bob");
		String old = pairing.issue("alice");
		String fresh = pairing.issue("alice");
		assertNull(pairing.redeem(old, "phone"));
		assertEquals("alice", pairing.redeem(fresh, "phone"));
		assertEquals("bob", pairing.redeem(bob, "phone"));
	}

	@Test
	void typedCodesMayHaveDashesSpacesAndLowercase() {
		String code = pairing.issue("alice");
		assertEquals("alice", pairing.redeem(" " + code.substring(0, 4).toLowerCase() + "-" + code.substring(4) + " ", "phone"));
	}

	@Test
	void tenWrongCodesBlockEvenTheRightOneUntilAMinutePasses() {
		String code = pairing.issue("alice");
		for (int i = 0; i < Pairing.MAX_FAILURES - 1; i++)
			assertNull(pairing.redeem("nope", "phone"));
		assertFalse(pairing.throttled("phone"));
		assertNull(pairing.redeem("nope", "phone"));
		assertTrue(pairing.throttled("phone"));
		assertNull(pairing.redeem(code, "phone"));
		now.addAndGet(Pairing.FAILURE_WINDOW_MS - 1);
		assertTrue(pairing.throttled("phone"));
		now.addAndGet(1);
		assertFalse(pairing.throttled("phone"));
		assertEquals("alice", pairing.redeem(code, "phone"));
	}

	@Test
	void oneGuesserDoesNotLockOutOthers() {
		String code = pairing.issue("alice");
		for (int i = 0; i < Pairing.MAX_FAILURES; i++)
			assertNull(pairing.redeem("nope", "stranger"));
		assertTrue(pairing.throttled("stranger"));
		assertFalse(pairing.throttled("phone"));
		assertEquals("alice", pairing.redeem(code, "phone"));
	}

	@Test
	void changingAddressOnlyHelpsUntilTheTotalLimit() {
		String code = pairing.issue("alice");
		for (int i = 0; i < Pairing.MAX_TOTAL_FAILURES - 1; i++)
			assertNull(pairing.redeem("nope", "stranger" + i));
		assertFalse(pairing.throttled("phone"));
		assertNull(pairing.redeem("nope", "one more"));
		assertTrue(pairing.throttled("phone"));
		assertNull(pairing.redeem(code, "phone"));
		now.addAndGet(Pairing.FAILURE_WINDOW_MS);
		assertEquals("alice", pairing.redeem(code, "phone"));
	}

	@Test
	void hashIsSha256AndTokensDiffer() {
		assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Pairing.hash("abc"));
		assertNotEquals(Pairing.newToken(), Pairing.newToken());
		assertEquals(43, Pairing.newToken().length());
	}
}
