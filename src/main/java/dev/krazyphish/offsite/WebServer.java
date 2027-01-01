package dev.krazyphish.offsite;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import net.minecraft.resources.ResourceLocation;
import dev.krazyphish.offsite.OffsiteService.OrderLine;
import dev.krazyphish.offsite.OffsiteService.OrderResult;

/** Serves the phone page and its API. Requests arrive on their own threads and hop to the server thread for game state. */
public class WebServer {
	static final int MAX_BODY = 4096;
	private static final int THREADS = 8;
	private static final int GAME_TIMEOUT_SECONDS = 5;

	private record Asset(String file, String type) {}

	private static final Map<String, Asset> ASSETS = Map.of(
		"/", new Asset("index.html", "text/html; charset=utf-8"),
		"/sw.js", new Asset("sw.js", "text/javascript; charset=utf-8"),
		"/manifest.webmanifest", new Asset("manifest.webmanifest", "application/manifest+json"),
		"/icon.png", new Asset("icon.png", "image/png"));

	private static class HttpError extends Exception {
		final int status;

		HttpError(int status, String message) {
			super(message);
			this.status = status;
		}
	}

	private final OffsiteService service;
	private final HttpServer http;
	private final ExecutorService threads;
	private final boolean localOnly;

	private WebServer(OffsiteService service, HttpServer http, boolean localOnly) {
		this.service = service;
		this.http = http;
		this.localOnly = localOnly;
		this.threads = Executors.newFixedThreadPool(THREADS,
			Thread.ofPlatform().name("Offsite web ", 0).daemon().factory());
	}

	/** Null if the port can't be opened. The game carries on without the page. */
	public static WebServer start(OffsiteService service, int port, boolean localOnly) {
		try {
			WebServer web = new WebServer(service, HttpServer.create(new InetSocketAddress(port), 0), localOnly);
			web.http.setExecutor(web.threads);
			web.http.createContext("/", web::handle);
			web.http.start();
			Offsite.LOGGER.info("Phone page is up on port {}", web.port());
			return web;
		} catch (IOException e) {
			Offsite.LOGGER.error("Could not open port {} for the phone page", port, e);
			return null;
		}
	}

	public int port() {
		return http.getAddress().getPort();
	}

	public void stop() {
		http.stop(0);
		threads.shutdownNow();
	}

	private void handle(HttpExchange exchange) throws IOException {
		try (exchange) {
			try {
				if (localOnly && !LocalNetwork.contains(exchange.getRemoteAddress().getAddress()))
					throw new HttpError(403, "Only reachable from the home network");
				String path = exchange.getRequestURI().getPath();
				Asset asset = ASSETS.get(path);
				if (asset != null)
					sendAsset(exchange, asset);
				else
					send(exchange, 200, "application/json", api(exchange, path).toString().getBytes(StandardCharsets.UTF_8));
			} catch (HttpError e) {
				JsonObject json = new JsonObject();
				json.addProperty("error", e.getMessage());
				send(exchange, e.status, "application/json", json.toString().getBytes(StandardCharsets.UTF_8));
			}
		} catch (RuntimeException e) {
			Offsite.LOGGER.error("Phone request failed", e);
		}
	}

	private JsonObject api(HttpExchange exchange, String path) throws HttpError, IOException {
		if (path.equals("/api/link")) {
			String code = string(body(exchange), "code");
			String caller = caller(exchange);
			if (service.pairing.throttled(caller))
				throw new HttpError(429, "Too many wrong codes. Wait a minute and try again.");
			String token = onServer(() -> service.linkPhone(code, caller));
			if (token == null)
				throw new HttpError(403, "That code is wrong or has expired. Right-click with an Off-Site Link for a new one.");
			JsonObject json = new JsonObject();
			json.addProperty("token", token);
			return json;
		}

		String token = token(exchange);
		GameProfile player = onServer(() -> service.phoneOwner(token));
		if (player == null)
			throw new HttpError(401, "This phone isn't linked");
		if (!onServer(() -> service.mayUse(player)))
			throw new HttpError(403, "You need to be an operator to use this");

		switch (path) {
			case "/api/state" -> {
				return onServer(() -> {
					JsonObject state = service.state(player);
					state.add("push", service.pushInfo(token));
					return state;
				});
			}
			case "/api/stock" -> {
				UUID id = uuid(body(exchange), "id");
				JsonObject stock = onServer(() -> service.stock(player.getId(), id));
				if (stock == null)
					throw new HttpError(404, "That stock list is gone");
				return stock;
			}
			case "/api/icons" -> {
				if (!(body(exchange).get("ids") instanceof JsonArray ids))
					throw new HttpError(400, "Missing \"ids\"");
				return onServer(() -> {
					JsonObject icons = new JsonObject();
					for (JsonElement id : ids) {
						byte[] png = id.isJsonPrimitive() ? service.icons.get(player.getId(), id.getAsString()) : null;
						if (png != null)
							icons.addProperty(id.getAsString(), Base64.getEncoder().encodeToString(png));
					}
					return icons;
				});
			}
			case "/api/switch" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				boolean on = bool(body, "on");
				if (!onServer(() -> service.setSwitch(player.getId(), id, on)))
					throw new HttpError(404, "That switch is gone");
				return new JsonObject();
			}
			case "/api/sensor" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				boolean sensor = bool(body, "sensor");
				if (!onServer(() -> service.setSensor(player.getId(), id, sensor)))
					throw new HttpError(404, "That's already gone");
				return new JsonObject();
			}
			case "/api/alert" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				String key = string(body, "key");
				int min = wholeNumber(body, "min");
				switch (onServer(() -> service.setAlert(player.getId(), id, key, min))) {
					case OK -> {}
					case GONE -> throw new HttpError(404, "That item isn't in stock any more");
					case BAD_AMOUNT -> throw new HttpError(400, "Pick a number from 0 to 1,000,000");
					case TOO_MANY -> throw new HttpError(409, "This stock list already has " + OffsiteService.MAX_ALERTS + " alerts");
				}
				return new JsonObject();
			}
			case "/api/address/remove" -> {
				String address = string(body(exchange), "address");
				if (!onServer(() -> service.removeAddress(player.getId(), address)))
					throw new HttpError(404, "That's already gone");
				return new JsonObject();
			}
			case "/api/saved/add" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				String name = string(body, "name");
				String address = string(body, "address");
				List<OrderLine> lines = orderLines(body);
				switch (onServer(() -> service.saveOrder(player.getId(), id, name, lines, address))) {
					case OK -> {}
					case GONE -> throw new HttpError(404, "Something in this order isn't in stock any more");
					case BAD_ORDER -> throw new HttpError(400, "That order isn't valid");
					case BAD_NAME -> throw new HttpError(400, "Names need 1 to " + OffsiteService.MAX_NAME_LENGTH + " characters");
					case NAME_TAKEN -> throw new HttpError(409, "You already use that name");
					case TOO_MANY -> throw new HttpError(409, "This stock list already has " + OffsiteService.MAX_SAVED_ORDERS + " saved orders");
				}
				return new JsonObject();
			}
			case "/api/saved/send" -> {
				UUID id = uuid(body(exchange), "id");
				checkSent(onServer(() -> service.sendSaved(player.getId(), id)));
				return new JsonObject();
			}
			case "/api/train" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				boolean paused = bool(body, "paused");
				if (!onServer(() -> service.setTrainPaused(player.getId(), id, paused)))
					throw new HttpError(404, "That train has no schedule to pause");
				return new JsonObject();
			}
			case "/api/push/on" -> {
				JsonObject body = body(exchange);
				WebPush.Target target = new WebPush.Target(string(body, "endpoint"), string(body, "key"), string(body, "auth"));
				if (!onServer(() -> service.subscribe(token, target)))
					throw new HttpError(400, "This browser's notification service isn't supported");
				return new JsonObject();
			}
			case "/api/push/off" -> {
				body(exchange);
				onServer(() -> {
					service.unsubscribe(token);
					return true;
				});
				return new JsonObject();
			}
			case "/api/share" -> {
				JsonObject body = body(exchange);
				UUID friend = uuid(body, "player");
				if (!bool(body, "on"))
					onServer(() -> {
						service.unshare(player.getId(), friend);
						return true;
					});
				else if (!onServer(() -> service.share(player, friend)))
					throw new HttpError(404, "Can't share with that player");
				return new JsonObject();
			}
			case "/api/share/leave" -> {
				UUID owner = uuid(body(exchange), "player");
				onServer(() -> {
					service.unshare(owner, player.getId());
					return true;
				});
				return new JsonObject();
			}
			case "/api/rename" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				String name = string(body, "name");
				switch (onServer(() -> service.rename(player.getId(), id, name))) {
					case OK -> {}
					case GONE -> throw new HttpError(404, "That's already gone");
					case BAD_NAME -> throw new HttpError(400, "Names need 1 to " + OffsiteService.MAX_NAME_LENGTH + " characters");
					case NAME_TAKEN -> throw new HttpError(409, "You already use that name");
				}
				return new JsonObject();
			}
			case "/api/remove" -> {
				UUID id = uuid(body(exchange), "id");
				if (!onServer(() -> service.remove(player.getId(), id)))
					throw new HttpError(404, "That's already gone");
				return new JsonObject();
			}
			case "/api/order" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				String address = string(body, "address");
				List<OrderLine> lines = orderLines(body);
				checkSent(onServer(() -> service.order(player.getId(), id, lines, address)));
				return new JsonObject();
			}
			case "/api/recipes" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				String query = string(body, "query");
				return stockAnswer(onServer(() -> service.findRecipes(player.getId(), id, query)));
			}
			case "/api/recipe" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				String key = string(body, "key");
				return stockAnswer(onServer(() -> service.recipe(player.getId(), id, key)));
			}
			case "/api/recipe/order" -> {
				JsonObject body = body(exchange);
				UUID id = uuid(body, "id");
				ResourceLocation recipe = ResourceLocation.tryParse(string(body, "recipe"));
				if (recipe == null)
					throw new HttpError(400, "That isn't a recipe");
				int times = wholeNumber(body, "times");
				String address = string(body, "address");
				checkSent(onServer(() -> service.orderRecipe(player.getId(), id, recipe, times, address)));
				return new JsonObject();
			}
			case "/api/unlink" -> {
				body(exchange);
				onServer(() -> {
					service.unlinkPhone(token);
					return true;
				});
				return new JsonObject();
			}
			default -> throw new HttpError(404, "Not found");
		}
	}

	private <T> T onServer(Supplier<T> task) throws HttpError {
		CompletableFuture<T> result = service.server.submit(task);
		try {
			return result.get(GAME_TIMEOUT_SECONDS, TimeUnit.SECONDS);
		} catch (TimeoutException e) {
			// Or a lagging server would act on this after the phone was told it failed.
			result.cancel(false);
			throw new HttpError(503, "The server is too busy to answer");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new HttpError(503, "The server is stopping");
		} catch (ExecutionException e) {
			Offsite.LOGGER.error("Phone request failed", e.getCause());
			throw new HttpError(500, "Something broke. The server log has details.");
		}
	}

	private static JsonObject stockAnswer(JsonObject answer) throws HttpError {
		if (answer == null)
			throw new HttpError(404, "That stock list is gone or locked");
		return answer;
	}

	private static void checkSent(OrderResult result) throws HttpError {
		switch (result) {
			case SENT -> {}
			case GONE -> throw new HttpError(404, "That's already gone");
			case LOCKED -> throw new HttpError(403, "Its owner has locked this stock network");
			case BAD_ORDER -> throw new HttpError(400, "That order isn't valid");
			case TOO_BIG -> throw new HttpError(400, "That's more than 100 packages. Split it into smaller orders.");
			case NOT_ENOUGH -> throw new HttpError(409, "There isn't enough in stock. Nothing was sent.");
			case BUSY -> throw new HttpError(409, "The packagers are backed up. Nothing was sent. Try again soon.");
		}
	}

	/**
	 * Who is asking, to count wrong codes. Behind a reverse proxy everyone has the proxy's address, so take its word.
	 * Someone on the home network could make this up, but then still runs into the limit for everybody together.
	 */
	static String caller(HttpExchange exchange) {
		InetAddress address = exchange.getRemoteAddress().getAddress();
		String forwarded = exchange.getRequestHeaders().getFirst("X-Real-IP");
		return forwarded != null && LocalNetwork.contains(address) ? forwarded : address.getHostAddress();
	}

	private static String token(HttpExchange exchange) throws HttpError {
		String header = exchange.getRequestHeaders().getFirst("Authorization");
		if (header == null || !header.startsWith("Bearer "))
			throw new HttpError(401, "This phone isn't linked");
		return header.substring("Bearer ".length());
	}

	private static JsonObject body(HttpExchange exchange) throws HttpError, IOException {
		if (!exchange.getRequestMethod().equals("POST"))
			throw new HttpError(405, "Use POST");
		byte[] bytes = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
		if (bytes.length > MAX_BODY)
			throw new HttpError(413, "Request too large");
		try {
			return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (JsonParseException | IllegalStateException e) {
			throw new HttpError(400, "Expected a JSON object");
		}
	}

	private static String string(JsonObject body, String key) throws HttpError {
		JsonElement value = body.get(key);
		if (value == null || !value.isJsonPrimitive())
			throw new HttpError(400, "Missing \"" + key + "\"");
		return value.getAsString();
	}

	private static List<OrderLine> orderLines(JsonObject body) throws HttpError {
		if (!(body.get("items") instanceof JsonArray items))
			throw new HttpError(400, "Missing \"items\"");
		List<OrderLine> lines = new ArrayList<>();
		for (JsonElement item : items) {
			if (!(item instanceof JsonObject line))
				throw new HttpError(400, "Each item must be an object");
			lines.add(new OrderLine(string(line, "key"), wholeNumber(line, "count")));
		}
		return lines;
	}

	private static int wholeNumber(JsonObject body, String key) throws HttpError {
		try {
			return new BigDecimal(string(body, key)).intValueExact();
		} catch (ArithmeticException | NumberFormatException e) {
			throw new HttpError(400, "\"" + key + "\" must be a whole number");
		}
	}

	private static boolean bool(JsonObject body, String key) throws HttpError {
		JsonElement value = body.get(key);
		if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
			throw new HttpError(400, "\"" + key + "\" must be true or false");
		return value.getAsBoolean();
	}

	private static UUID uuid(JsonObject body, String key) throws HttpError {
		try {
			return UUID.fromString(string(body, key));
		} catch (IllegalArgumentException e) {
			throw new HttpError(400, "\"" + key + "\" is not an id");
		}
	}

	private static void sendAsset(HttpExchange exchange, Asset asset) throws IOException {
		try (InputStream in = WebServer.class.getResourceAsStream("/offsite_web/" + asset.file())) {
			send(exchange, 200, asset.type(), in.readAllBytes());
		}
	}

	private static void send(HttpExchange exchange, int status, String type, byte[] bytes) throws IOException {
		var headers = exchange.getResponseHeaders();
		headers.set("Content-Type", type);
		headers.set("Cache-Control", "no-store");
		headers.set("X-Content-Type-Options", "nosniff");
		headers.set("Referrer-Policy", "no-referrer");
		headers.set("Content-Security-Policy",
			"default-src 'self'; img-src 'self' data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'; worker-src 'self'; frame-ancestors 'none'");
		exchange.sendResponseHeaders(status, bytes.length);
		exchange.getResponseBody().write(bytes);
	}
}
