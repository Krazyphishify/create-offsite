package dev.krazyphish.offsite;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.Signature;
import java.security.spec.ECPrivateKeySpec;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.sun.net.httpserver.HttpServer;

class WebPushTest {
	private static final String BROWSER_KEY = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
	private static final String BROWSER_AUTH = "BTBZMqHH6r4Tts7J_aSIgg";

	private static byte[] bytes(String base64) {
		return Base64.getUrlDecoder().decode(base64);
	}

	/** The inputs are RFC 8291's example. The result was worked out from them with Python's http_ece. */
	@Test
	void encryptsLikeTheStandardsExample() throws Exception {
		KeyPair ours = new KeyPair(
			WebPush.publicKey(bytes("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8")),
			KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(
				new BigInteger(1, bytes("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw")), WebPush.curve())));
		byte[] sealed = WebPush.encrypt("When I grow up, I want to be a watermelon".getBytes(StandardCharsets.UTF_8),
			bytes(BROWSER_KEY), bytes(BROWSER_AUTH), ours, bytes("DGv6ra1nlYgDCS1FRnbzlw"));
		assertEquals("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
			Base64.getUrlEncoder().withoutPadding().encodeToString(sealed));
	}

	@Test
	void requestIsSignedForThatServiceOnly() throws Exception {
		AtomicReference<String> authorization = new AtomicReference<>();
		AtomicReference<String> encoding = new AtomicReference<>();
		AtomicReference<byte[]> body = new AtomicReference<>();
		HttpServer service = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		service.createContext("/", exchange -> {
			authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
			encoding.set(exchange.getRequestHeaders().getFirst("Content-Encoding"));
			body.set(exchange.getRequestBody().readAllBytes());
			exchange.sendResponseHeaders(201, -1);
			exchange.close();
		});
		service.start();
		WebPush.Identity identity = WebPush.newIdentity();
		try {
			var target = new WebPush.Target("http://127.0.0.1:" + service.getAddress().getPort() + "/send/abc", BROWSER_KEY, BROWSER_AUTH);
			assertEquals(201, HttpClient.newHttpClient().send(WebPush.request(target, identity, "https://example.com", "hello", 1000),
				HttpResponse.BodyHandlers.discarding()).statusCode());
		} finally {
			service.stop(0);
		}
		assertEquals("aes128gcm", encoding.get());
		assertEquals(16 + 5 + 65 + "hello".length() + 1 + 16, body.get().length);

		String[] parts = authorization.get().substring("vapid t=".length()).split(", k=");
		assertEquals(identity.publicText(), parts[1]);
		String[] jwt = parts[0].split("\\.");
		assertEquals("{\"aud\":\"https://127.0.0.1:" + service.getAddress().getPort() + "\",\"exp\":" + (1000 + 12 * 60 * 60)
			+ ",\"sub\":\"https://example.com\"}", new String(bytes(jwt[1]), StandardCharsets.UTF_8));
		Signature check = Signature.getInstance("SHA256withECDSAinP1363Format");
		check.initVerify(WebPush.publicKey(identity.publicKey()));
		check.update((jwt[0] + "." + jwt[1]).getBytes(StandardCharsets.US_ASCII));
		assertTrue(check.verify(bytes(jwt[2])));
	}

	@Test
	void refusesKeysThatMakeNoSense() {
		WebPush.Identity identity = WebPush.newIdentity();
		byte[] offCurve = bytes(BROWSER_KEY);
		offCurve[64] ^= 1;
		for (String key : new String[] {"", "%%%", "AAAA", Base64.getUrlEncoder().encodeToString(offCurve)})
			assertThrows(GeneralSecurityException.class, () -> WebPush.request(
				new WebPush.Target("https://fcm.googleapis.com/x", key, BROWSER_AUTH), identity, "https://example.com", "hi", 0), key);
	}

	@ParameterizedTest
	@CsvSource({
		"https://fcm.googleapis.com/fcm/send/abc,true",
		"https://updates.push.services.mozilla.com/wpush/v2/abc,true",
		"https://web.push.apple.com/abc,true",
		"https://wns2-par02p.notify.windows.com/w/?token=abc,true",
		"http://fcm.googleapis.com/fcm/send/abc,false",
		"https://fcm.googleapis.com:8443/abc,false",
		"https://evilfcm.googleapis.com.example.com/abc,false",
		"https://notfcm.googleapis.com/abc,false",
		"https://fcm.googleapis.com@192.168.1.1/abc,false",
		"https://192.168.1.1/abc,false",
		"nonsense,false",
		"https://,false",
	})
	void onlySendsToBrowsersOwnServices(String endpoint, boolean expected) {
		assertEquals(expected, WebPush.isService(endpoint));
	}
}
