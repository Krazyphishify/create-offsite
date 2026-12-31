package dev.krazyphish.offsite;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/** Short-lived, single-use codes that tie a phone to whoever ran the command in game. */
public class Pairing<T> {
	public static final long CODE_LIFETIME_MS = 5 * 60_000;
	/** Per caller, so a stranger guessing at a public address can't stop anyone else from linking. */
	public static final int MAX_FAILURES = 10;
	/** From everybody together, in case someone keeps changing address. */
	public static final int MAX_TOTAL_FAILURES = 100;
	public static final long FAILURE_WINDOW_MS = 60_000;
	static final int CODE_LENGTH = 8;
	/** No 0/O, 1/I/L: these get typed by hand. */
	static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";

	private static final SecureRandom RANDOM = new SecureRandom();

	private record Pending<T>(T owner, long expiresAt) {}

	private record Failure(String caller, long at) {}

	private final LongSupplier clock;
	private final Map<String, Pending<T>> codes = new HashMap<>();
	private final Deque<Failure> failures = new ArrayDeque<>();

	public Pairing(LongSupplier clock) {
		this.clock = clock;
	}

	/** A new code replaces any earlier one for the same owner. */
	public synchronized String issue(T owner) {
		codes.values().removeIf(p -> p.owner().equals(owner));
		StringBuilder code = new StringBuilder();
		for (int i = 0; i < CODE_LENGTH; i++)
			code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		codes.put(code.toString(), new Pending<>(owner, clock.getAsLong() + CODE_LIFETIME_MS));
		return code.toString();
	}

	/** True once this caller has sent too many wrong codes lately; nothing is accepted from it until the window passes. */
	public synchronized boolean throttled(String caller) {
		long now = clock.getAsLong();
		while (!failures.isEmpty() && now - failures.peekFirst().at() >= FAILURE_WINDOW_MS)
			failures.removeFirst();
		return failures.size() >= MAX_TOTAL_FAILURES
			|| failures.stream().filter(f -> f.caller().equals(caller)).count() >= MAX_FAILURES;
	}

	/** Uses up the code. Null if it is wrong, spent or expired, or while throttled. */
	public synchronized T redeem(String input, String caller) {
		if (throttled(caller))
			return null;
		long now = clock.getAsLong();
		codes.values().removeIf(p -> now >= p.expiresAt());
		Pending<T> pending = codes.remove(normalise(input));
		if (pending == null) {
			failures.addLast(new Failure(caller, now));
			return null;
		}
		return pending.owner();
	}

	private static String normalise(String input) {
		return input.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
	}

	public static String newToken() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** Only hashes are saved, so a leaked world folder does not hand out logins. */
	public static String hash(String token) {
		try {
			return HexFormat.of().formatHex(
				MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
