package dev.krazyphish.offsite.gametest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.Create;
import com.simibubi.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour;
import com.simibubi.create.content.logistics.packagerLink.LogisticsNetwork;
import com.simibubi.create.content.redstone.link.LinkBehaviour;
import com.simibubi.create.content.redstone.link.RedstoneLinkBlock;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;

import dev.krazyphish.offsite.Offsite;
import dev.krazyphish.offsite.OffsiteData;
import dev.krazyphish.offsite.OffsiteService;
import dev.krazyphish.offsite.OffsiteService.AddResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Offsite.ID)
@PrefixGameTestTemplate(false)
public class OffsiteGameTests {
	private static final BlockPos LINK = new BlockPos(2, 2, 2);
	private static final BlockPos OTHER = new BlockPos(4, 2, 2);

	/** Each test uses its own frequency: they all run side by side, in link range of each other. */
	private static void receiver(GameTestHelper t, BlockPos pos, Item first, Item second) {
		t.setBlock(pos.below(), Blocks.STONE);
		t.setBlock(pos, AllBlocks.REDSTONE_LINK.getDefaultState()
			.setValue(RedstoneLinkBlock.FACING, Direction.UP));
		// Like a player would: links are placed as transmitters, then flipped.
		t.runAfterDelay(3, () -> t.setBlock(pos, t.getBlockState(pos).setValue(RedstoneLinkBlock.RECEIVER, true)));
		t.runAfterDelay(6, () -> {
			LinkBehaviour link = BlockEntityBehaviour.get(t.getLevel(), t.absolutePos(pos), LinkBehaviour.TYPE);
			link.setFrequency(true, new ItemStack(first));
			link.setFrequency(false, new ItemStack(second));
		});
	}

	private static AddResult add(GameTestHelper t, UUID owner, BlockPos pos, String name) {
		return Offsite.service().add(owner, t.getLevel(), t.absolutePos(pos), name);
	}

	private static JsonObject state(UUID owner) {
		return Offsite.service().state(new GameProfile(owner, "Tester"));
	}

	private static UUID firstId(UUID owner, String list) {
		return UUID.fromString(state(owner).getAsJsonArray(list).get(0).getAsJsonObject().get("id").getAsString());
	}

	private static void powered(GameTestHelper t, BlockPos pos, boolean expected) {
		t.assertBlockProperty(pos, RedstoneLinkBlock.POWERED, expected);
	}

	private static void same(GameTestHelper t, Object expected, Object actual, String what) {
		t.assertTrue(expected.equals(actual), what + ": expected " + expected + " but was " + actual);
	}

	@GameTest(template = "empty")
	public static void switchDrivesOnlyItsOwnFrequency(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, LINK, Items.DIAMOND, Items.STICK);
		receiver(t, OTHER, Items.STICK, Items.DIAMOND);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				same(t, AddResult.SWITCH, add(t, owner, LINK, "Gate"), "add");
				t.assertTrue(Offsite.service().setSwitch(owner, firstId(owner, "switches"), true), "switch exists");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, LINK, true);
				powered(t, OTHER, false);
				JsonObject json = state(owner).getAsJsonArray("switches").get(0).getAsJsonObject();
				t.assertTrue(json.get("on").getAsBoolean(), "reported on");
				t.assertTrue(json.get("loaded").getAsBoolean(), "reported loaded");
				Offsite.service().setSwitch(owner, firstId(owner, "switches"), false);
			})
			.thenIdle(5)
			.thenExecute(() -> powered(t, LINK, false))
			.thenSucceed();
	}

	@GameTest(template = "empty")
	public static void linkPlacedAfterSwitchedOnStillPowersUp(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, LINK, Items.EMERALD, Items.STICK);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, owner, LINK, "Gate");
				Offsite.service().setSwitch(owner, firstId(owner, "switches"), true);
				receiver(t, OTHER, Items.EMERALD, Items.STICK);
			})
			.thenIdle(14)
			.thenExecute(() -> powered(t, OTHER, true))
			.thenSucceed();
	}

	@GameTest(template = "empty")
	public static void removingALiveSwitchCutsThePower(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, LINK, Items.GOLD_INGOT, Items.STICK);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, owner, LINK, "Gate");
				Offsite.service().setSwitch(owner, firstId(owner, "switches"), true);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, LINK, true);
				t.assertFalse(Offsite.service().remove(owner, "Gat"), "wrong name removes nothing");
				t.assertTrue(Offsite.service().remove(owner, "gate"), "removed, whatever the case");
				same(t, 0, state(owner).getAsJsonArray("switches").size(), "switches left");
			})
			.thenIdle(5)
			.thenExecute(() -> powered(t, LINK, false))
			.thenSucceed();
	}

	@GameTest(template = "empty")
	public static void playersCannotTouchEachOthersSwitches(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		UUID stranger = UUID.randomUUID();
		receiver(t, LINK, Items.IRON_INGOT, Items.STICK);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, owner, LINK, "Gate");
				UUID id = firstId(owner, "switches");
				t.assertFalse(Offsite.service().setSwitch(stranger, id, true), "stranger refused");
				t.assertFalse(Offsite.service().remove(stranger, "Gate"), "stranger can't remove");
				same(t, 0, state(stranger).getAsJsonArray("switches").size(), "stranger sees");
				t.assertFalse(state(owner).getAsJsonArray("switches").get(0).getAsJsonObject().get("on").getAsBoolean(), "still off");
				same(t, AddResult.SWITCH, add(t, stranger, LINK, "Gate"), "names are per player");
			})
			.thenIdle(5)
			.thenExecute(() -> powered(t, LINK, false))
			.thenSucceed();
	}

	@GameTest(template = "empty")
	public static void badAddsAreRefusedAndSaveNothing(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, LINK, Items.COAL, Items.STICK);
		receiver(t, OTHER, Items.AIR, Items.AIR);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				same(t, AddResult.NOTHING_THERE, add(t, owner, LINK.below(), "Stone"), "stone");
				same(t, AddResult.NO_FREQUENCY, add(t, owner, OTHER, "Untuned"), "untuned");
				same(t, AddResult.BAD_NAME, add(t, owner, LINK, "  "), "blank");
				same(t, AddResult.BAD_NAME, add(t, owner, LINK, "x".repeat(33)), "33 letters");
				same(t, 0L, Offsite.service().names(owner).count(), "nothing saved");
				same(t, AddResult.SWITCH, add(t, owner, LINK, "x".repeat(32)), "32 letters");
				same(t, AddResult.NAME_TAKEN, add(t, owner, LINK, "X".repeat(32)), "same name again");
			})
			.thenSucceed();
	}

	/** One frequency slot may be left empty, and that is a channel of its own. */
	@GameTest(template = "empty")
	public static void halfTunedLinksWork(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, LINK, Items.LAPIS_LAZULI, Items.AIR);
		receiver(t, OTHER, Items.AIR, Items.LAPIS_LAZULI);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				same(t, AddResult.SWITCH, add(t, owner, LINK, "First only"), "first slot only");
				same(t, AddResult.SWITCH, add(t, owner, OTHER, "Second only"), "second slot only");
				Offsite.service().setSwitch(owner, firstId(owner, "switches"), true);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, LINK, true);
				powered(t, OTHER, false);
			})
			.thenSucceed();
	}

	@GameTest(template = "empty")
	public static void everythingSurvivesASaveAndLoad(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, LINK, Items.QUARTZ, Items.STICK);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, owner, LINK, "Gate");
				Offsite.service().setSwitch(owner, firstId(owner, "switches"), true);
				OffsiteService service = Offsite.service();
				String token = service.linkPhone(service.pairing.issue(new GameProfile(owner, "Tester")));

				var registries = t.getLevel().registryAccess();
				CompoundTag saved = OffsiteData.get(t.getLevel().getServer()).save(new CompoundTag(), registries);
				t.assertFalse(saved.toString().contains(token), "the token itself is never saved");
				CompoundTag gate = null;
				for (Tag tag : saved.getList("Switches", Tag.TAG_COMPOUND))
					if (((CompoundTag) tag).getUUID("Owner").equals(owner))
						gate = (CompoundTag) tag;
				CompoundTag broken = gate.copy();
				broken.putString("Name", "Broken");
				broken.getCompound("First").putString("id", "gonemod:gone");
				saved.getList("Switches", Tag.TAG_COMPOUND).add(broken);

				OffsiteData loaded = load(saved, t);
				var back = loaded.switches.stream().filter(s -> s.owner.equals(owner)).toList();
				same(t, 1, back.size(), "the unreadable switch is left out");
				same(t, "Gate", back.get(0).name, "name");
				same(t, 15, back.get(0).getTransmittedStrength(), "still on");
				same(t, t.absolutePos(LINK), back.get(0).getLocation(), "position");
				same(t, BlockEntityBehaviour.get(t.getLevel(), t.absolutePos(LINK), LinkBehaviour.TYPE).getNetworkKey(),
					back.get(0).getNetworkKey(), "frequency");
				t.assertTrue(loaded.phones.values().stream().anyMatch(p -> p.getId().equals(owner) && p.getName().equals("Tester")), "phone");
				t.assertTrue(loaded.save(new CompoundTag(), registries).toString().contains("gonemod:gone"), "unreadable switch is kept on disk");
			})
			.thenSucceed();
	}

	private static OffsiteData load(CompoundTag tag, GameTestHelper t) {
		try {
			var method = OffsiteData.class.getDeclaredMethod("load", CompoundTag.class, net.minecraft.core.HolderLookup.Provider.class);
			method.setAccessible(true);
			return (OffsiteData) method.invoke(null, tag, t.getLevel().registryAccess());
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	private static final BlockPos STOCK_LINK = new BlockPos(3, 3, 3);

	private static void warehouse(GameTestHelper t) {
		t.setBlock(STOCK_LINK.below(2), Blocks.BARREL);
		BarrelBlockEntity barrel = t.getBlockEntity(STOCK_LINK.below(2));
		barrel.setItem(0, new ItemStack(Items.DIAMOND, 64));
		barrel.setItem(1, new ItemStack(Items.DIAMOND, 6));
		barrel.setItem(2, new ItemStack(AllBlocks.COGWHEEL.asItem(), 3));
		t.setBlock(STOCK_LINK.below(), AllBlocks.PACKAGER.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
		t.setBlock(STOCK_LINK, AllBlocks.STOCK_LINK.getDefaultState()
			.setValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR));
	}

	private static int count(JsonObject stock, String name) {
		for (var item : stock.getAsJsonArray("items"))
			if (item.getAsJsonObject().get("name").getAsString().equals(name))
				return item.getAsJsonObject().get("count").getAsInt();
		return 0;
	}

	@GameTest(template = "empty", timeoutTicks = 200)
	public static void stockIsCountedLiveAndRespectsLocks(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		warehouse(t);
		t.startSequence().thenIdle(30)
			.thenExecute(() -> {
				same(t, AddResult.STOCK, add(t, owner, STOCK_LINK, "Main"), "add");
				JsonObject stock = Offsite.service().stock(owner, firstId(owner, "stocks"));
				same(t, "ok", stock.get("status").getAsString(), "status");
				same(t, 70, count(stock, "Diamond"), "diamonds");
				same(t, 3, count(stock, "Cogwheel"), "modded names are readable");
				same(t, 2, stock.getAsJsonArray("items").size(), "kinds of item");
				t.assertTrue(Offsite.service().stock(UUID.randomUUID(), firstId(owner, "stocks")) == null, "stranger refused");
				t.<BarrelBlockEntity>getBlockEntity(STOCK_LINK.below(2)).setItem(1, ItemStack.EMPTY);
			})
			.thenIdle(45)
			.thenExecute(() -> {
				same(t, 64, count(Offsite.service().stock(owner, firstId(owner, "stocks")), "Diamond"), "after taking 6");
				LogisticsNetwork network = network(t);
				network.locked = true;
				network.owner = owner;
				same(t, "ok", Offsite.service().stock(owner, firstId(owner, "stocks")).get("status").getAsString(), "own lock");
				network.owner = UUID.randomUUID();
				JsonObject locked = Offsite.service().stock(owner, firstId(owner, "stocks"));
				same(t, "locked", locked.get("status").getAsString(), "someone else's lock");
				same(t, 0, locked.getAsJsonArray("items").size(), "locked items");
				same(t, AddResult.LOCKED, add(t, owner, STOCK_LINK, "Again"), "adding a locked network");
				t.destroyBlock(STOCK_LINK);
			})
			.thenIdle(5)
			.thenExecute(() -> same(t, "missing",
				Offsite.service().stock(owner, firstId(owner, "stocks")).get("status").getAsString(), "after breaking it"))
			.thenSucceed();
	}

	private static LogisticsNetwork network(GameTestHelper t) {
		return Create.LOGISTICS.logisticsNetworks.get(
			BlockEntityBehaviour.get(t.getLevel(), t.absolutePos(STOCK_LINK), LogisticallyLinkedBehaviour.TYPE).freqId);
	}

	// Over real HTTP

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	private static HttpResponse<String> http(String path, String token, String body) {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + Offsite.web().port() + path));
		if (token != null)
			request.header("Authorization", "Bearer " + token);
		if (body != null)
			request.POST(HttpRequest.BodyPublishers.ofString(body));
		try {
			return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}

	private static void status(int expected, HttpResponse<String> response, String what) {
		if (response.statusCode() != expected)
			throw new IllegalStateException(what + ": expected " + expected + " but got " + response.statusCode() + " " + response.body());
	}

	@GameTest(template = "empty", timeoutTicks = 20000)
	public static void phoneWorksOverHttp(GameTestHelper t) {
		GameProfile op = new GameProfile(UUID.randomUUID(), "Operator");
		GameProfile visitor = new GameProfile(UUID.randomUUID(), "Visitor");
		t.getLevel().getServer().getPlayerList().getOps().add(new ServerOpListEntry(op, 2, false));
		receiver(t, LINK, Items.AMETHYST_SHARD, Items.STICK);
		CompletableFuture<?>[] done = new CompletableFuture<?>[1];
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, op.getId(), LINK, "Gate");
				String code = Offsite.service().pairing.issue(op);
				String visitorCode = Offsite.service().pairing.issue(visitor);
				UUID id = firstId(op.getId(), "switches");
				done[0] = CompletableFuture.runAsync(() -> phone(code, visitorCode, id));
			})
			.thenWaitUntil(() -> t.assertTrue(done[0].isDone(), "still talking"))
			.thenExecute(() -> {
				done[0].join();
				powered(t, LINK, true);
			})
			.thenSucceed();
	}

	private static void phone(String code, String visitorCode, UUID id) {
		HttpResponse<String> page = http("/", null, null);
		status(200, page, "page");
		if (!page.body().contains("Link this phone"))
			throw new IllegalStateException("wrong page");
		status(200, http("/icon.png", null, null), "icon");
		status(200, http("/manifest.webmanifest", null, null), "manifest");

		status(401, http("/api/state", null, null), "no token");
		status(401, http("/api/state", "made-up", null), "wrong token");
		status(401, http("/api/switch", "made-up", "{\"id\":\"" + id + "\",\"on\":true}"), "switch with wrong token");
		status(405, http("/api/link", null, null), "GET link");
		status(400, http("/api/link", null, "nonsense"), "not json");
		status(400, http("/api/link", null, "{}"), "no code");
		status(403, http("/api/link", null, "{\"code\":\"WRONG\"}"), "wrong code");
		status(413, http("/api/link", null, " ".repeat(4097)), "too big");
		status(400, http("/api/link", null, " ".repeat(4096)), "just fits, but isn't json");

		HttpResponse<String> linked = http("/api/link", null, "{\"code\":\"" + code + "\"}");
		status(200, linked, "link");
		String token = JsonParser.parseString(linked.body()).getAsJsonObject().get("token").getAsString();
		status(403, http("/api/link", null, "{\"code\":\"" + code + "\"}"), "code used twice");

		String visitorToken = JsonParser.parseString(http("/api/link", null, "{\"code\":\"" + visitorCode + "\"}").body())
			.getAsJsonObject().get("token").getAsString();
		status(403, http("/api/state", visitorToken, null), "not an operator");

		HttpResponse<String> state = http("/api/state", token, null);
		status(200, state, "state");
		JsonArray switches = JsonParser.parseString(state.body()).getAsJsonObject().getAsJsonArray("switches");
		if (switches.size() != 1 || !switches.get(0).getAsJsonObject().get("name").getAsString().equals("Gate"))
			throw new IllegalStateException("wrong switches " + switches);

		status(400, http("/api/switch", token, "{\"id\":\"" + id + "\",\"on\":\"true\"}"), "on as text");
		status(400, http("/api/switch", token, "{\"id\":\"nope\",\"on\":true}"), "bad id");
		status(404, http("/api/switch", token, "{\"id\":\"" + UUID.randomUUID() + "\",\"on\":true}"), "unknown id");
		status(404, http("/api/stock", token, "{\"id\":\"" + id + "\"}"), "a switch is not a stock list");
		status(404, http("/api/other", token, null), "unknown path");
		status(200, http("/api/switch", token, "{\"id\":\"" + id + "\",\"on\":true}"), "switch on");

		status(200, http("/api/unlink", token, "{}"), "unlink");
		status(401, http("/api/state", token, null), "after unlinking");
	}
}
