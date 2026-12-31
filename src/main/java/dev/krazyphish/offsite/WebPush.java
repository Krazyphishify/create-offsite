package dev.krazyphish.offsite;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Sends notifications to browsers: RFC 8030 delivery, RFC 8291 encryption and RFC 8292 (VAPID) identification. */
public class WebPush {
	/** What a browser hands out when somebody turns notifications on. Keys are base64url, as the browser gives them. */
	public record Target(String endpoint, String key, String auth) {}

	/** Who we say we are. A browser only accepts messages from the key it subscribed to, so this has to be kept. */
	public record Identity(byte[] privateKey, byte[] publicKey) {
		public String publicText() {
			return ENCODER.encodeToString(publicKey);
		}
	}

	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String CURVE = "secp256r1";
	private static final int COORDINATE = 32;
	private static final int RECORD_SIZE = 4096;
	/** Push services drop bigger messages. */
	static final int MAX_TEXT = 3000;
	private static final int KEEP_SECONDS = 12 * 60 * 60;
	private static final int TOKEN_SECONDS = 12 * 60 * 60;
	private static final Duration TIMEOUT = Duration.ofSeconds(20);

	/** The browsers' own services. Phones tell us where to send to, and that must not turn this server into a proxy. */
	private static final List<String> SERVICES = List.of("fcm.googleapis.com", "push.services.mozilla.com",
		"push.apple.com", "notify.windows.com");

	private static HttpClient client;

	public static boolean isService(String endpoint) {
		try {
			URI uri = URI.create(endpoint);
			return "https".equals(uri.getScheme()) && uri.getPort() == -1 && uri.getUserInfo() == null && uri.getHost() != null
				&& SERVICES.stream().anyMatch(s -> uri.getHost().equals(s) || uri.getHost().endsWith("." + s));
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	public static Identity newIdentity() {
		try {
			KeyPair pair = newPair();
			return new Identity(pair.getPrivate().getEncoded(), point((ECPublicKey) pair.getPublic()));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The response's status code. Throws right away if the target's keys make no sense. */
	public static CompletableFuture<Integer> send(Target target, Identity identity, String contact, String text)
		throws GeneralSecurityException {
		if (client == null)
			client = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
		return client.sendAsync(request(target, identity, contact, text, System.currentTimeMillis() / 1000),
			HttpResponse.BodyHandlers.discarding()).thenApply(HttpResponse::statusCode);
	}

	static HttpRequest request(Target target, Identity identity, String contact, String text, long now)
		throws GeneralSecurityException {
		byte[] salt = new byte[16];
		RANDOM.nextBytes(salt);
		byte[] body = encrypt(text.getBytes(StandardCharsets.UTF_8), decode(target.key()), decode(target.auth()), newPair(), salt);
		URI endpoint = URI.create(target.endpoint());
		return HttpRequest.newBuilder(endpoint).timeout(TIMEOUT)
			.header("Authorization", "vapid t=" + token(endpoint, identity, contact, now) + ", k=" + identity.publicText())
			.header("Content-Encoding", "aes128gcm")
			.header("Content-Type", "application/octet-stream")
			.header("TTL", String.valueOf(KEEP_SECONDS))
			.POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
	}

	private static String token(URI endpoint, Identity identity, String contact, long now) throws GeneralSecurityException {
		String claims = "{\"aud\":\"https://" + endpoint.getAuthority() + "\",\"exp\":" + (now + TOKEN_SECONDS)
			+ ",\"sub\":\"" + contact + "\"}";
		String unsigned = encode("{\"typ\":\"JWT\",\"alg\":\"ES256\"}") + "." + encode(claims);
		PrivateKey key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(identity.privateKey()));
		Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
		signature.initSign(key);
		signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
		return unsigned + "." + ENCODER.encodeToString(signature.sign());
	}

	static byte[] encrypt(byte[] text, byte[] theirKey, byte[] auth, KeyPair ours, byte[] salt) throws GeneralSecurityException {
		KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
		agreement.init(ours.getPrivate());
		agreement.doPhase(publicKey(theirKey), true);
		byte[] ourKey = point((ECPublicKey) ours.getPublic());

		byte[] secret = expand(hmac(auth, agreement.generateSecret()), concat(ascii("WebPush: info\0"), theirKey, ourKey), 32);
		byte[] seed = hmac(salt, secret);
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(expand(seed, ascii("Content-Encoding: aes128gcm\0"), 16), "AES"),
			new GCMParameterSpec(128, expand(seed, ascii("Content-Encoding: nonce\0"), 12)));
		// A 2 after the text marks the last record. There is only ever one.
		byte[] sealed = cipher.doFinal(concat(text, new byte[] {2}));
		return concat(salt, ByteBuffer.allocate(5).putInt(RECORD_SIZE).put((byte) ourKey.length).array(), ourKey, sealed);
	}

	/** HKDF's expand step, for results of one block or less. */
	private static byte[] expand(byte[] seed, byte[] info, int length) throws GeneralSecurityException {
		return Arrays.copyOf(hmac(seed, concat(info, new byte[] {1})), length);
	}

	private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(key, "HmacSHA256"));
		return mac.doFinal(data);
	}

	private static KeyPair newPair() throws GeneralSecurityException {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec(CURVE));
		return generator.generateKeyPair();
	}

	static ECParameterSpec curve() throws GeneralSecurityException {
		AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
		parameters.init(new ECGenParameterSpec(CURVE));
		return parameters.getParameterSpec(ECParameterSpec.class);
	}

	static PublicKey publicKey(byte[] point) throws GeneralSecurityException {
		if (point.length != 1 + 2 * COORDINATE || point[0] != 4)
			throw new GeneralSecurityException("Not an uncompressed P-256 point");
		BigInteger x = new BigInteger(1, Arrays.copyOfRange(point, 1, 1 + COORDINATE));
		BigInteger y = new BigInteger(1, Arrays.copyOfRange(point, 1 + COORDINATE, point.length));
		return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), curve()));
	}

	private static byte[] point(ECPublicKey key) {
		return concat(new byte[] {4}, coordinate(key.getW().getAffineX()), coordinate(key.getW().getAffineY()));
	}

	/** BigInteger leaves out leading zeros, and adds one to keep the number positive. */
	private static byte[] coordinate(BigInteger value) {
		byte[] bytes = value.toByteArray();
		byte[] result = new byte[COORDINATE];
		int length = Math.min(bytes.length, COORDINATE);
		System.arraycopy(bytes, bytes.length - length, result, COORDINATE - length, length);
		return result;
	}

	private static byte[] decode(String text) throws GeneralSecurityException {
		try {
			return DECODER.decode(text);
		} catch (IllegalArgumentException e) {
			throw new GeneralSecurityException("Not base64url", e);
		}
	}

	private static String encode(String text) {
		return ENCODER.encodeToString(text.getBytes(StandardCharsets.UTF_8));
	}

	private static byte[] ascii(String text) {
		return text.getBytes(StandardCharsets.US_ASCII);
	}

	private static byte[] concat(byte[]... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] part : parts)
			out.writeBytes(part);
		return out.toByteArray();
	}
}
