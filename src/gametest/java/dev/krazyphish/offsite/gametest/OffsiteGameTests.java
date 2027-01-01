package dev.krazyphish.offsite.gametest;

import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.tags.ItemTags;
import net.minecraft.core.NonNullList;
import dev.krazyphish.offsite.Recipes;
import com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts;
import com.simibubi.create.content.logistics.packager.repackager.PackageRepackageHelper;
import net.minecraft.resources.ResourceLocation;
import java.util.Map;
import java.util.HashMap;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.AllItems;
import com.simibubi.create.Create;
import com.simibubi.create.content.equipment.clipboard.ClipboardBlockEntity;
import com.simibubi.create.content.equipment.clipboard.ClipboardContent;
import com.simibubi.create.content.equipment.clipboard.ClipboardEntry;
import com.simibubi.create.content.equipment.clipboard.ClipboardOverrides;
import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.box.PackageItem;
import com.simibubi.create.content.logistics.packager.PackagerBlockEntity;
import com.simibubi.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour;
import com.simibubi.create.content.logistics.packagerLink.LogisticsNetwork;
import com.simibubi.create.content.redstone.link.LinkBehaviour;
import com.simibubi.create.content.redstone.link.RedstoneLinkBlock;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TrainIconType;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.filtering.FilteringBehaviour;

import dev.krazyphish.offsite.LowStockWatch;
import dev.krazyphish.offsite.Offsite;
import dev.krazyphish.offsite.OffsiteConfig;
import dev.krazyphish.offsite.OffsiteData;
import dev.krazyphish.offsite.OffsiteData.Alert;
import dev.krazyphish.offsite.OffsiteService;
import dev.krazyphish.offsite.Pairing;
import dev.krazyphish.offsite.PhoneSwitch;
import dev.krazyphish.offsite.OffsiteNetwork;
import dev.krazyphish.offsite.WebPush;
import dev.krazyphish.offsite.OffsiteService.AddResult;
import dev.krazyphish.offsite.OffsiteService.Added;
import dev.krazyphish.offsite.OffsiteService.AddedAddresses;
import dev.krazyphish.offsite.OffsiteService.AlertResult;
import dev.krazyphish.offsite.OffsiteService.OrderLine;
import dev.krazyphish.offsite.OffsiteService.OrderResult;
import dev.krazyphish.offsite.OffsiteService.RenameResult;
import dev.krazyphish.offsite.OffsiteService.SaveResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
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

	private static Added add(GameTestHelper t, UUID owner, BlockPos pos) {
		return Offsite.service().add(owner, t.getLevel(), t.absolutePos(pos));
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
				same(t, new Added(AddResult.SWITCH, "Diamond + Stick"), add(t, owner, LINK), "add");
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
				add(t, owner, LINK);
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
				add(t, owner, LINK);
				Offsite.service().setSwitch(owner, firstId(owner, "switches"), true);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, LINK, true);
				t.assertFalse(Offsite.service().remove(owner, UUID.randomUUID()), "wrong id removes nothing");
				t.assertTrue(Offsite.service().remove(owner, firstId(owner, "switches")), "removed");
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
				add(t, owner, LINK);
				UUID id = firstId(owner, "switches");
				t.assertFalse(Offsite.service().setSwitch(stranger, id, true), "stranger refused");
				t.assertFalse(Offsite.service().remove(stranger, id), "stranger can't remove");
				same(t, RenameResult.GONE, Offsite.service().rename(stranger, id, "Mine"), "stranger can't rename");
				same(t, 0, state(stranger).getAsJsonArray("switches").size(), "stranger sees");
				t.assertFalse(state(owner).getAsJsonArray("switches").get(0).getAsJsonObject().get("on").getAsBoolean(), "still off");
				same(t, "Iron Ingot + Stick", add(t, stranger, LINK).name(), "names are per player");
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
				same(t, new Added(AddResult.NOTHING_THERE, ""), add(t, owner, LINK.below()), "stone");
				same(t, new Added(AddResult.NO_FREQUENCY, ""), add(t, owner, OTHER), "untuned");
				same(t, 0, Offsite.service().entries(owner).size(), "nothing saved");
				same(t, new Added(AddResult.SWITCH, "Coal + Stick"), add(t, owner, LINK), "good one");
				same(t, new Added(AddResult.ALREADY_ADDED, "Coal + Stick"), add(t, owner, LINK), "same one again");
				same(t, 1, Offsite.service().entries(owner).size(), "saved once");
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
				same(t, new Added(AddResult.SWITCH, "Lapis Lazuli"), add(t, owner, LINK), "first slot only");
				same(t, new Added(AddResult.SWITCH, "Lapis Lazuli 2"), add(t, owner, OTHER), "second slot only");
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
				add(t, owner, LINK);
				Offsite.service().setSwitch(owner, firstId(owner, "switches"), true);
				OffsiteService service = Offsite.service();
				String token = service.linkPhone(service.pairing.issue(new GameProfile(owner, "Tester")), "phone");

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
				same(t, "Quartz + Stick", back.get(0).name().replace("Nether ", ""), "name");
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
				same(t, new Added(AddResult.STOCK, "Stock"), add(t, owner, STOCK_LINK), "add");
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
				same(t, AddResult.LOCKED, add(t, UUID.randomUUID(), STOCK_LINK).result(), "adding a locked network");
				t.destroyBlock(STOCK_LINK);
			})
			.thenIdle(5)
			.thenExecute(() -> same(t, "missing",
				Offsite.service().stock(owner, firstId(owner, "stocks")).get("status").getAsString(), "after breaking it"))
			.thenSucceed();
	}

	@GameTest(template = "empty")
	public static void renaming(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, LINK, Items.REDSTONE, Items.STICK);
		receiver(t, OTHER, Items.REDSTONE, Items.STICK);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				OffsiteService service = Offsite.service();
				same(t, "Redstone Dust + Stick", add(t, owner, LINK).name(), "first");
				same(t, "Redstone Dust + Stick 2", add(t, owner, OTHER).name(), "same frequency, second link");
				UUID id = firstId(owner, "switches");
				same(t, RenameResult.BAD_NAME, service.rename(owner, id, "  "), "blank");
				same(t, RenameResult.BAD_NAME, service.rename(owner, id, "x".repeat(33)), "33 letters");
				same(t, RenameResult.OK, service.rename(owner, id, "x".repeat(32)), "32 letters");
				same(t, RenameResult.NAME_TAKEN, service.rename(owner, id, "redstone dust + stick 2"), "taken, whatever the case");
				same(t, RenameResult.OK, service.rename(owner, id, " Gate "), "good name");
				same(t, RenameResult.OK, service.rename(owner, id, "GATE"), "its own name in capitals");
				same(t, "GATE", service.entries(owner).get(0).name(), "new name");
			})
			.thenSucceed();
	}

	@GameTest(template = "empty")
	public static void addingARetunedLinkMovesItsSwitch(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, LINK, Items.COPPER_INGOT, Items.STICK);
		receiver(t, OTHER, Items.COPPER_INGOT, Items.STICK);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, owner, LINK);
				Offsite.service().setSwitch(owner, firstId(owner, "switches"), true);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, OTHER, true);
				BlockEntityBehaviour.get(t.getLevel(), t.absolutePos(LINK), LinkBehaviour.TYPE)
					.setFrequency(false, new ItemStack(Items.FLINT));
				same(t, new Added(AddResult.RETUNED, "Copper Ingot + Stick"), add(t, owner, LINK), "retuned");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, LINK, true);
				powered(t, OTHER, false);
				same(t, 1, Offsite.service().entries(owner).size(), "still one switch");
			})
			.thenSucceed();
	}

	/** Ships move a link by saving the block, removing it, and loading that data at the new spot. */
	@GameTest(template = "empty")
	public static void switchFollowsAMovedLink(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, LINK, Items.SADDLE, Items.STICK);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, owner, LINK);
				var registries = t.getLevel().registryAccess();
				var state = t.getBlockState(LINK);
				CompoundTag saved = t.getBlockEntity(LINK).saveWithFullMetadata(registries);
				t.setBlock(LINK, Blocks.AIR);
				t.setBlock(OTHER.below(), Blocks.STONE);
				t.setBlock(OTHER, state);
				t.getBlockEntity(OTHER).loadWithComponents(saved, registries);
			})
			.thenIdle(15)
			.thenExecute(() -> {
				PhoneSwitch moved = OffsiteData.get(t.getLevel().getServer()).switches.stream()
					.filter(s -> s.owner.equals(owner)).findFirst().orElseThrow();
				same(t, t.absolutePos(OTHER), moved.pos().pos(), "switch position");
				same(t, new Added(AddResult.ALREADY_ADDED, "Saddle + Stick"), add(t, owner, OTHER), "still the same switch");
				Offsite.service().setSwitch(owner, moved.id, true);
			})
			.thenIdle(5)
			.thenExecute(() -> powered(t, OTHER, true))
			.thenSucceed();
	}

	/** Through the real click path, so Create gets its chance to grab the item for the frequency slot. */
	@GameTest(template = "empty")
	public static void clickingALinkWithTheItemAddsIt(GameTestHelper t) {
		receiver(t, LINK, Items.CLAY_BALL, Items.STICK);
		var player = FakePlayerFactory.get(t.getLevel(), new GameProfile(UUID.randomUUID(), "Clicker"));
		// Another test turns on operatorsOnly for everyone.
		t.getLevel().getServer().getPlayerList().getOps().add(new ServerOpListEntry(player.getGameProfile(), 2, false));
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				BlockPos pos = t.absolutePos(LINK);
				ItemStack item = new ItemStack(Offsite.LINK_ITEM.get());
				player.setItemInHand(InteractionHand.MAIN_HAND, item);
				var before = BlockEntityBehaviour.get(t.getLevel(), pos, LinkBehaviour.TYPE).getNetworkKey();
				var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);

				player.setShiftKeyDown(true);
				player.gameMode.useItemOn(player, t.getLevel(), item, InteractionHand.MAIN_HAND, hit);
				same(t, 0, Offsite.service().entries(player.getUUID()).size(), "sneaking adds nothing");
				player.setShiftKeyDown(false);
				player.gameMode.useItemOn(player, t.getLevel(), item, InteractionHand.MAIN_HAND, hit);
				var entries = Offsite.service().entries(player.getUUID());
				same(t, 1, entries.size(), "added");
				same(t, before, BlockEntityBehaviour.get(t.getLevel(), pos, LinkBehaviour.TYPE).getNetworkKey(), "frequency untouched");

				UUID id = entries.get(0).id();
				OffsiteNetwork.handle(player, new OffsiteNetwork.Action(OffsiteNetwork.Kind.RENAME, id, "Gate"));
				same(t, "Gate", Offsite.service().entries(player.getUUID()).get(0).name(), "renamed from the screen");
				player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
				OffsiteNetwork.handle(player, new OffsiteNetwork.Action(OffsiteNetwork.Kind.REMOVE, id, ""));
				same(t, 1, Offsite.service().entries(player.getUUID()).size(), "ignored without the item in hand");
				player.setItemInHand(InteractionHand.MAIN_HAND, item);
				OffsiteNetwork.handle(player, new OffsiteNetwork.Action(OffsiteNetwork.Kind.REMOVE, id, ""));
				same(t, 0, Offsite.service().entries(player.getUUID()).size(), "removed from the screen");
			})
			.thenSucceed();
	}

	@GameTest(template = "empty")
	public static void itemIsCraftable(GameTestHelper t) {
		var grid = CraftingInput.of(3, 3, java.util.List.of(
			ItemStack.EMPTY, AllItems.TRANSMITTER.asStack(), ItemStack.EMPTY,
			AllItems.BRASS_INGOT.asStack(), AllItems.ELECTRON_TUBE.asStack(), AllItems.BRASS_INGOT.asStack(),
			ItemStack.EMPTY, AllBlocks.COGWHEEL.asStack(), ItemStack.EMPTY));
		var recipe = t.getLevel().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, t.getLevel());
		t.assertTrue(recipe.isPresent(), "recipe found");
		t.assertTrue(recipe.get().value().assemble(grid, t.getLevel().registryAccess()).is(Offsite.LINK_ITEM.get()), "makes the item");
		t.succeed();
	}

	@GameTest(template = "empty")
	public static void iconIdsFollowLooksNotWear(GameTestHelper t) {
		OffsiteService service = Offsite.service();
		ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
		ItemStack worn = sword.copy();
		worn.setDamageValue(100);
		ItemStack dyed = new ItemStack(Items.LEATHER_HELMET);
		dyed.set(net.minecraft.core.component.DataComponents.DYED_COLOR, new net.minecraft.world.item.component.DyedItemColor(0xFF0000, true));
		same(t, service.iconId(sword), service.iconId(sword.copyWithCount(1)), "same item");
		same(t, 32, service.iconId(sword).length(), "id length");
		t.assertFalse(service.iconId(sword).equals(service.iconId(new ItemStack(Items.IRON_SWORD))), "other item");
		t.assertFalse(service.iconId(dyed).equals(service.iconId(new ItemStack(Items.LEATHER_HELMET))), "dyed");
		same(t, service.iconId(sword), service.iconId(worn), "worn");
		t.succeed();
	}

	private static JsonObject sensor(UUID owner) {
		return state(owner).getAsJsonArray("sensors").get(0).getAsJsonObject();
	}

	@GameTest(template = "empty")
	public static void sendingLinksBecomeSensors(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		receiver(t, OTHER, Items.BRICK, Items.STICK);
		t.setBlock(LINK.below(), Blocks.STONE);
		t.setBlock(LINK, AllBlocks.REDSTONE_LINK.getDefaultState().setValue(RedstoneLinkBlock.FACING, Direction.UP));
		t.runAfterDelay(6, () -> {
			LinkBehaviour link = BlockEntityBehaviour.get(t.getLevel(), t.absolutePos(LINK), LinkBehaviour.TYPE);
			link.setFrequency(true, new ItemStack(Items.BRICK));
			link.setFrequency(false, new ItemStack(Items.STICK));
		});
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				same(t, new Added(AddResult.SENSOR, "Brick + Stick"), add(t, owner, LINK), "add");
				same(t, 0, state(owner).getAsJsonArray("switches").size(), "not a switch");
				same(t, 0, sensor(owner).get("strength").getAsInt(), "unpowered");
				t.setBlock(LINK.below(), Blocks.REDSTONE_BLOCK);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				same(t, 15, sensor(owner).get("strength").getAsInt(), "powered");
				UUID id = firstId(owner, "sensors");
				OffsiteService service = Offsite.service();
				t.assertFalse(service.setSwitch(owner, id, true), "a sensor can't be flipped");
				t.assertFalse(service.setSensor(UUID.randomUUID(), id, false), "stranger refused");
				t.setBlock(LINK.below(), Blocks.STONE);
				t.assertTrue(service.setSensor(owner, id, false), "now a switch");
				t.assertTrue(service.setSwitch(owner, id, true), "which can be flipped");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, OTHER, true);
				Offsite.service().setSensor(owner, firstId(owner, "switches"), true);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, OTHER, false);
				OffsiteData back = load(OffsiteData.get(t.getLevel().getServer())
					.save(new CompoundTag(), t.getLevel().registryAccess()), t);
				t.assertTrue(back.switches.stream().filter(s -> s.owner.equals(owner)).allMatch(PhoneSwitch::isSensor), "saved as a sensor");
				t.setBlock(LINK, Blocks.AIR);
				t.assertFalse(sensor(owner).has("strength"), "no reading without the link");
			})
			.thenSucceed();
	}

	/** A receiving link can be read too: it shows what it gets. */
	@GameTest(template = "empty")
	public static void sensorsReadReceivers(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		UUID other = UUID.randomUUID();
		receiver(t, LINK, Items.BONE, Items.STICK);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, owner, LINK);
				Offsite.service().setSensor(owner, firstId(owner, "switches"), true);
				add(t, other, LINK);
				Offsite.service().setSwitch(other, firstId(other, "switches"), true);
			})
			.thenIdle(5)
			.thenExecute(() -> same(t, 15, sensor(owner).get("strength").getAsInt(), "received"))
			.thenSucceed();
	}

	private static JsonArray low(UUID owner) {
		return state(owner).getAsJsonArray("low");
	}

	@GameTest(template = "empty", timeoutTicks = 200)
	public static void lowStockIsFlagged(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		warehouse(t);
		t.startSequence().thenIdle(30)
			.thenExecute(() -> {
				add(t, owner, STOCK_LINK);
				OffsiteService service = Offsite.service();
				UUID id = firstId(owner, "stocks");
				String diamond = key(owner, "Diamond");
				same(t, AlertResult.GONE, service.setAlert(UUID.randomUUID(), id, diamond, 5), "stranger");
				same(t, AlertResult.GONE, service.setAlert(owner, id, "minecraft:dirt#0", 5), "not in stock");
				same(t, AlertResult.BAD_AMOUNT, service.setAlert(owner, id, diamond, -1), "negative");
				same(t, AlertResult.BAD_AMOUNT, service.setAlert(owner, id, diamond, 1_000_001), "too high");
				same(t, AlertResult.OK, service.setAlert(owner, id, diamond, 1_000_000), "highest");
				same(t, 1, low(owner).size(), "70 is below a million");
				same(t, AlertResult.OK, service.setAlert(owner, id, diamond, 70), "exactly what's there");
				same(t, 0, low(owner).size(), "70 isn't below 70");
				same(t, AlertResult.OK, service.setAlert(owner, id, diamond, 71), "one more");
				JsonObject alert = low(owner).get(0).getAsJsonObject();
				same(t, 70, alert.get("count").getAsInt(), "count");
				same(t, 71, alert.get("min").getAsInt(), "min");
				t.assertFalse(alert.get("partial").getAsBoolean(), "everything is loaded");
				same(t, 1L, OffsiteData.get(t.getLevel().getServer()).alerts.stream().filter(a -> a.stock().equals(id)).count(), "alerts kept");
				BarrelBlockEntity barrel = t.getBlockEntity(STOCK_LINK.below(2));
				barrel.setItem(0, ItemStack.EMPTY);
				barrel.setItem(1, ItemStack.EMPTY);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				UUID id = firstId(owner, "stocks");
				same(t, 0, low(owner).get(0).getAsJsonObject().get("count").getAsInt(), "ran out");
				same(t, 2, Offsite.service().stock(owner, id).getAsJsonArray("items").size(), "still listed");
				String diamond = key(owner, "Diamond");
				same(t, OrderResult.NOT_ENOUGH, Offsite.service().order(owner, id, List.of(new OrderLine(diamond, 1)), "Home"), "can't order it");
				OffsiteData back = load(OffsiteData.get(t.getLevel().getServer())
					.save(new CompoundTag(), t.getLevel().registryAccess()), t);
				t.assertTrue(back.alerts.stream().anyMatch(a -> a.stock().equals(id) && a.min() == 71 && a.item().is(Items.DIAMOND)), "saved");
				LogisticsNetwork network = network(t);
				network.locked = true;
				network.owner = UUID.randomUUID();
				same(t, 0, low(owner).size(), "nothing leaks from a locked network");
				network.locked = false;
				same(t, AlertResult.OK, Offsite.service().setAlert(owner, id, diamond, 0), "cleared while at zero");
				same(t, 0, low(owner).size(), "no alert");
				same(t, 1, Offsite.service().stock(owner, id).getAsJsonArray("items").size(), "gone from the list");
				Offsite.service().setAlert(owner, id, key(owner, "Cogwheel"), 9);
				Offsite.service().remove(owner, id);
				t.assertFalse(OffsiteData.get(t.getLevel().getServer()).alerts.stream().anyMatch(a -> a.stock().equals(id)), "alerts go with their list");
			})
			.thenSucceed();
	}

	private static void clipboard(GameTestHelper t, List<List<ClipboardEntry>> pages) {
		t.setBlock(LINK.below(), Blocks.STONE);
		t.setBlock(LINK, AllBlocks.CLIPBOARD.getDefaultState()
			.setValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR));
		t.getBlockEntity(LINK).setComponents(net.minecraft.core.component.DataComponentMap.builder()
			.set(AllDataComponents.CLIPBOARD_CONTENT, new ClipboardContent(ClipboardOverrides.ClipboardType.WRITTEN, pages, false)).build());
	}

	private static ClipboardEntry line(String text, boolean checked) {
		return new ClipboardEntry(checked, net.minecraft.network.chat.Component.literal(text));
	}

	private static String addresses(UUID owner) {
		return state(owner).getAsJsonArray("addresses").toString();
	}

	@GameTest(template = "empty")
	public static void clipboardsGiveTheirAddresses(GameTestHelper t) {
		String longest = "a".repeat(25);
		clipboard(t, List.of(
			List.of(line("#Workshop", false), line("# Iron Farm ", false), line("buy cogs", false), line("#", false), line("#  ", false)),
			List.of(line("#Workshop", false), line("#Old base", true), line("#" + longest, false), line("#" + longest + "a", false))));
		var player = FakePlayerFactory.get(t.getLevel(), new GameProfile(UUID.randomUUID(), "Clipper"));
		t.getLevel().getServer().getPlayerList().getOps().add(new ServerOpListEntry(player.getGameProfile(), 2, false));
		UUID owner = player.getUUID();
		t.runAfterDelay(5, () -> {
			OffsiteService service = Offsite.service();
			BlockPos pos = t.absolutePos(LINK);
			ItemStack item = new ItemStack(Offsite.LINK_ITEM.get());
			player.setItemInHand(InteractionHand.MAIN_HAND, item);
			player.gameMode.useItemOn(player, t.getLevel(), item, InteractionHand.MAIN_HAND,
				new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
			same(t, "[\"Workshop\",\"Iron Farm\",\"" + longest + "\"]", addresses(owner), "taken with a real click");
			ClipboardBlockEntity board = t.getBlockEntity(LINK);
			same(t, new AddedAddresses(0, 3, 1), service.addAddresses(owner, board), "a second time");
			UUID other = UUID.randomUUID();
			same(t, "[]", addresses(other), "other players");
			t.assertFalse(service.removeAddress(other, "Workshop"), "nothing of theirs to remove");
			t.assertTrue(service.removeAddress(owner, "Workshop"), "removed");
			t.assertFalse(service.removeAddress(owner, "Workshop"), "only once");
			OffsiteData back = load(OffsiteData.get(t.getLevel().getServer())
				.save(new CompoundTag(), t.getLevel().registryAccess()), t);
			same(t, List.of("Iron Farm", longest), back.addresses.get(owner), "saved");
			same(t, new AddedAddresses(1, 2, 1), service.addAddresses(owner, board), "put back");

			List<ClipboardEntry> many = new ArrayList<>();
			for (int i = 0; i < OffsiteService.MAX_ADDRESSES + 1; i++)
				many.add(line("#Stop " + i, false));
			clipboard(t, List.of(many));
			same(t, new AddedAddresses(OffsiteService.MAX_ADDRESSES, 0, 1), service.addAddresses(other, t.getBlockEntity(LINK)), "one more than fits");
			clipboard(t, List.of(List.of(line("shopping", false))));
			same(t, new AddedAddresses(0, 0, 0), service.addAddresses(owner, t.getBlockEntity(LINK)), "no addresses");
			t.succeed();
		});
	}

	@GameTest(template = "empty", timeoutTicks = 200)
	public static void savedOrdersCanBeSentAgain(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		warehouse(t);
		t.startSequence().thenIdle(30)
			.thenExecute(() -> {
				add(t, owner, STOCK_LINK);
				OffsiteService service = Offsite.service();
				UUID stock = firstId(owner, "stocks");
				List<OrderLine> lines = List.of(new OrderLine(key(owner, "Diamond"), 40), new OrderLine(key(owner, "Cogwheel"), 1));
				same(t, SaveResult.GONE, service.saveOrder(UUID.randomUUID(), stock, "Weekly", lines, "Home"), "stranger");
				same(t, SaveResult.BAD_NAME, service.saveOrder(owner, stock, " ", lines, "Home"), "no name");
				same(t, SaveResult.BAD_ORDER, service.saveOrder(owner, stock, "Weekly", lines, " "), "no address");
				same(t, SaveResult.BAD_ORDER, service.saveOrder(owner, stock, "Weekly", List.of(), "Home"), "nothing in it");
				same(t, SaveResult.GONE, service.saveOrder(owner, stock, "Weekly", List.of(new OrderLine("minecraft:dirt#0", 1)), "Home"), "not in stock");
				same(t, SaveResult.OK, service.saveOrder(owner, stock, " Weekly ", lines, " Home "), "good one");
				same(t, SaveResult.NAME_TAKEN, service.saveOrder(owner, stock, "WEEKLY", lines, "Home"), "same name");
				same(t, 0, state(UUID.randomUUID()).getAsJsonArray("saved").size(), "stranger sees");

				UUID id = firstId(owner, "saved");
				OffsiteData back = load(OffsiteData.get(t.getLevel().getServer())
					.save(new CompoundTag(), t.getLevel().registryAccess()), t);
				var saved = back.savedOrders.stream().filter(o -> o.id().equals(id)).findFirst().orElseThrow();
				same(t, "Weekly to Home", saved.name() + " to " + saved.address(), "saved");
				same(t, 40, saved.items().get(0).count(), "saved count");
				t.assertTrue(saved.items().get(0).item().is(Items.DIAMOND), "saved item");

				same(t, OrderResult.GONE, service.sendSaved(UUID.randomUUID(), id), "stranger sends");
				same(t, RenameResult.GONE, service.rename(UUID.randomUUID(), id, "Mine"), "stranger renames");
				same(t, RenameResult.OK, service.rename(owner, id, "Monthly"), "rename");
				same(t, OrderResult.SENT, service.sendSaved(owner, id), "sent");
				BarrelBlockEntity barrel = t.getBlockEntity(STOCK_LINK.below(2));
				same(t, 30, barrel.countItem(Items.DIAMOND), "diamonds left");
				PackagerBlockEntity packager = t.getBlockEntity(STOCK_LINK.below());
				same(t, "Home", PackageItem.getAddress(packager.heldBox), "address");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				OffsiteService service = Offsite.service();
				UUID id = firstId(owner, "saved");
				same(t, OrderResult.NOT_ENOUGH, service.sendSaved(owner, id), "30 left, 40 wanted");
				same(t, 30, t.<BarrelBlockEntity>getBlockEntity(STOCK_LINK.below(2)).countItem(Items.DIAMOND), "nothing taken");
				LogisticsNetwork network = network(t);
				network.locked = true;
				network.owner = UUID.randomUUID();
				same(t, OrderResult.LOCKED, service.sendSaved(owner, id), "locked");
				network.locked = false;
				t.assertFalse(service.remove(UUID.randomUUID(), id), "stranger removes");
				t.assertTrue(service.remove(owner, id), "removed");
				same(t, 0, state(owner).getAsJsonArray("saved").size(), "none left");
				UUID stock = firstId(owner, "stocks");
				service.saveOrder(owner, stock, "Again", List.of(new OrderLine(key(owner, "Diamond"), 1)), "Home");
				service.remove(owner, stock);
				t.assertFalse(OffsiteData.get(t.getLevel().getServer()).savedOrders.stream().anyMatch(o -> o.stock().equals(stock)), "orders go with their list");
			})
			.thenSucceed();
	}

	/** What a real train does is in {@link TrainGameTests}. */
	@GameTest(template = "empty")
	public static void onlyScheduledTrainsCanBePaused(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		Train train = new Train(UUID.randomUUID(), owner, null, List.of(), List.of(), false,
			net.minecraft.network.chat.Component.literal("Ore Express"), TrainIconType.getDefault(), 0);
		OffsiteService service = Offsite.service();
		Create.RAILWAYS.trains.put(train.id, train);
		try {
			t.assertFalse(service.setTrainPaused(owner, train.id, true), "no schedule, nothing to pause");
			train.runtime.schedule = new com.simibubi.create.content.trains.schedule.Schedule();
			train.runtime.paused = false;
			t.assertFalse(service.setTrainPaused(UUID.randomUUID(), train.id, true), "stranger refused");
			same(t, "running", trainSchedule(owner), "before");
			t.assertTrue(service.setTrainPaused(owner, train.id, true), "accepted");
			t.assertFalse(train.runtime.paused, "not until it is at a station");
			same(t, "pausing", trainSchedule(owner), "after");
			t.assertTrue(service.setTrainPaused(owner, train.id, false), "changed our mind");
			same(t, "running", trainSchedule(owner), "back to running");
			train.runtime.paused = train.runtime.completed = true;
			t.assertFalse(service.setTrainPaused(owner, train.id, false), "a finished schedule doesn't restart");
		} finally {
			Create.RAILWAYS.trains.remove(train.id);
		}
		t.succeed();
	}

	private static String trainSchedule(UUID owner) {
		return state(owner).getAsJsonArray("trains").get(0).getAsJsonObject().get("schedule").getAsString();
	}

	@GameTest(template = "empty", timeoutTicks = 2000)
	public static void lowStockIsAnnouncedOnce(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		warehouse(t);
		OffsiteData data = OffsiteData.get(t.getLevel().getServer());
		AtomicLong now = new AtomicLong(1_000_000_000L);
		List<String> heard = new ArrayList<>();
		LowStockWatch watch = new LowStockWatch(data, now::get, owner::equals,
			(player, news) -> news.forEach(low -> heard.add(low.count() + " " + low.item() + " in " + low.list())));
		BarrelBlockEntity[] barrel = new BarrelBlockEntity[1];
		t.startSequence().thenIdle(30)
			.thenExecute(() -> {
				barrel[0] = t.getBlockEntity(STOCK_LINK.below(2));
				add(t, owner, STOCK_LINK);
				UUID id = firstId(owner, "stocks");
				Offsite.service().setAlert(owner, id, key(owner, "Diamond"), 50);
				Offsite.service().setAlert(owner, id, key(owner, "Cogwheel"), 9);
				look(watch);
				same(t, List.of(), heard, "one is fine, and one was low when the alert was set");
				barrel[0].setItem(0, ItemStack.EMPTY);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				watch.check();
				same(t, List.of(), heard, "a single low reading may be a glitch");
				look(watch);
				same(t, List.of("6 Diamond in Stock"), heard, "low, said once");
				t.assertTrue(load(data.save(new CompoundTag(), t.getLevel().registryAccess()), t).alerts.stream()
					.filter(a -> a.item().is(Items.DIAMOND) && a.stock().equals(firstId(owner, "stocks"))).allMatch(Alert::told), "remembered over a restart");
				barrel[0].setItem(0, new ItemStack(Items.DIAMOND, 64));
			})
			.thenIdle(5)
			.thenExecute(() -> {
				look(watch);
				barrel[0].setItem(0, ItemStack.EMPTY);
			})
			.thenIdle(5)
			.thenExecute(() -> {
				now.addAndGet(LowStockWatch.COOLDOWN_MS - 1);
				look(watch);
				same(t, 1, heard.size(), "low again, but too soon");
				now.addAndGet(1);
				LogisticsNetwork network = network(t);
				network.locked = true;
				network.owner = UUID.randomUUID();
				look(watch);
				same(t, 1, heard.size(), "nothing leaks from a locked network");
				network.locked = false;
				look(watch);
				same(t, 2, heard.size(), "after half an hour it may speak up again");
				Offsite.service().remove(owner, firstId(owner, "stocks"));
			})
			.thenSucceed();
	}

	private static void look(LowStockWatch watch) {
		watch.check();
		watch.check();
	}

	private static boolean isOn(UUID owner) {
		return state(owner).getAsJsonArray("switches").get(0).getAsJsonObject().get("on").getAsBoolean();
	}

	@GameTest(template = "empty")
	public static void everyoneOnALinkSharesOneSwitch(GameTestHelper t) {
		UUID alice = UUID.randomUUID();
		UUID bob = UUID.randomUUID();
		receiver(t, LINK, Items.STRING, Items.STICK);
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, alice, LINK);
				Offsite.service().setSwitch(alice, firstId(alice, "switches"), true);
				add(t, bob, LINK);
				t.assertTrue(isOn(bob), "Bob joins a switch that is on");
				Offsite.service().setSwitch(bob, firstId(bob, "switches"), false);
				t.assertFalse(isOn(alice), "Alice sees Bob turn it off");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, LINK, false);
				Offsite.service().setSwitch(alice, firstId(alice, "switches"), true);
				Offsite.service().remove(alice, firstId(alice, "switches"));
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, LINK, true);
				t.assertTrue(isOn(bob), "Bob still has it, and it is still on");
				BlockEntityBehaviour.get(t.getLevel(), t.absolutePos(LINK), LinkBehaviour.TYPE).setFrequency(false, new ItemStack(Items.FEATHER));
				add(t, alice, LINK);
				t.assertTrue(isOn(alice), "Alice joins again, on the new frequency");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				powered(t, LINK, true);
				Offsite.service().setSwitch(bob, firstId(bob, "switches"), false);
			})
			.thenIdle(5)
			.thenExecute(() -> powered(t, LINK, false))
			.thenSucceed();
	}

	@GameTest(template = "empty", timeoutTicks = 200)
	public static void friendsCanUseButNotChange(GameTestHelper t) {
		GameProfile alice = new GameProfile(UUID.randomUUID(), "Alice");
		GameProfile bob = new GameProfile(UUID.randomUUID(), "Bob");
		UUID a = alice.getId();
		UUID b = bob.getId();
		warehouse(t);
		receiver(t, new BlockPos(5, 2, 5), Items.EGG, Items.STICK);
		t.startSequence().thenIdle(30)
			.thenExecute(() -> {
				OffsiteService service = Offsite.service();
				add(t, a, STOCK_LINK);
				add(t, a, new BlockPos(5, 2, 5));
				UUID stock = firstId(a, "stocks");
				UUID gate = firstId(a, "switches");
				String diamond = key(a, "Diamond");
				List<OrderLine> one = List.of(new OrderLine(diamond, 1));
				service.setAlert(a, stock, diamond, 500);
				service.saveOrder(a, stock, "Weekly", one, "Home");
				UUID saved = firstId(a, "saved");

				t.assertFalse(service.share(alice, b), "nobody we know");
				// Another test turns on operatorsOnly for everyone.
				t.getLevel().getServer().getPlayerList().getOps().add(new ServerOpListEntry(bob, 2, false));
				String phone = Pairing.hash(service.linkPhone(service.pairing.issue(bob), "phone"));
				OffsiteData data = OffsiteData.get(t.getLevel().getServer());
				data.pushTargets.put(phone, new WebPush.Target("https://fcm.googleapis.com/x", "a", "b"));
				t.assertTrue(service.pushPhones(a).isEmpty(), "no notifications before sharing");
				t.assertFalse(service.share(alice, a), "not with yourself");
				same(t, OrderResult.GONE, service.order(b, stock, one, "Home"), "before sharing");
				t.assertTrue(service.share(alice, b), "shared");
				t.assertTrue(service.share(alice, b), "again is fine");

				same(t, List.of(phone), service.pushPhones(a), "Bob hears about Alice's low stock");
				// Don't let the watcher really send to the made-up address.
				data.pushTargets.remove(phone);

				// Bob's own friend gets nothing of Alice's.
				GameProfile carol = new GameProfile(UUID.randomUUID(), "Carol");
				service.linkPhone(service.pairing.issue(carol), "phone");
				t.assertTrue(service.share(bob, carol.getId()), "Bob shares with Carol");
				same(t, 0, state(carol.getId()).getAsJsonArray("stocks").size(), "not passed on");
				t.assertFalse(service.setSwitch(carol.getId(), gate, true), "Carol can't flip Alice's switch");

				JsonObject seen = state(b);
				for (String list : List.of("switches", "stocks", "saved")) {
					same(t, 1, seen.getAsJsonArray(list).size(), list);
					same(t, "Alice", seen.getAsJsonArray(list).get(0).getAsJsonObject().get("from").getAsString(), list + " from");
				}
				same(t, 1, seen.getAsJsonArray("low").size(), "low");
				same(t, 0, state(a).getAsJsonObject("sharing").getAsJsonArray("from").size(), "one way only");
				t.assertFalse(state(a).getAsJsonArray("stocks").get(0).getAsJsonObject().has("from"), "Alice's own");

				t.assertTrue(service.stock(b, stock).getAsJsonArray("items").size() > 0, "sees stock");
				t.assertTrue(service.setSwitch(b, gate, true) && isOn(a), "flips");
				same(t, RenameResult.GONE, service.rename(b, stock, "Mine"), "rename list");
				same(t, RenameResult.GONE, service.rename(b, gate, "Mine"), "rename switch");
				same(t, RenameResult.GONE, service.rename(b, saved, "Mine"), "rename order");
				t.assertFalse(service.remove(b, stock) || service.remove(b, gate) || service.remove(b, saved), "remove");
				t.assertFalse(service.setSensor(b, gate, true), "convert");
				same(t, AlertResult.GONE, service.setAlert(b, stock, diamond, 0), "warning");
				same(t, SaveResult.GONE, service.saveOrder(b, stock, "Bob's", one, "Home"), "save order");

				LogisticsNetwork network = network(t);
				network.locked = true;
				network.owner = a;
				same(t, OrderResult.SENT, service.order(b, stock, one, "Home"), "orders from Alice's locked network");
				network.owner = UUID.randomUUID();
				same(t, OrderResult.LOCKED, service.order(b, stock, one, "Home"), "but not if Alice is locked out too");
				network.locked = false;
			})
			.thenIdle(5)
			.thenExecute(() -> {
				OffsiteService service = Offsite.service();
				UUID stock = firstId(a, "stocks");
				same(t, OrderResult.SENT, service.sendSaved(b, firstId(a, "saved")), "sends a saved order");
				add(t, b, new BlockPos(5, 2, 5));
				same(t, 1, state(b).getAsJsonArray("switches").size(), "no duplicate once Bob adds it too");
				t.assertFalse(state(b).getAsJsonArray("switches").get(0).getAsJsonObject().has("from"), "Bob's own");
				OffsiteData back = load(OffsiteData.get(t.getLevel().getServer())
					.save(new CompoundTag(), t.getLevel().registryAccess()), t);
				t.assertTrue(back.shares.contains(new OffsiteData.Share(alice, bob)), "saved");

				service.unshare(b, a);
				t.assertTrue(service.stock(b, stock) != null, "the wrong way around ends nothing");
				service.unshare(a, b);
				t.assertTrue(service.stock(b, stock) == null, "over");
				same(t, 0, state(b).getAsJsonArray("stocks").size(), "gone from Bob's phone");
				same(t, OrderResult.GONE, service.sendSaved(b, firstId(a, "saved")), "can't send any more");
			})
			.thenSucceed();
	}

	private static JsonObject way(UUID owner, UUID stock, Item item, String recipe) {
		String key = null;
		for (var f : Offsite.service().findRecipes(owner, stock, new ItemStack(item).getHoverName().getString()).getAsJsonArray("found"))
			if (f.getAsJsonObject().get("name").getAsString().equals(new ItemStack(item).getHoverName().getString()))
				key = f.getAsJsonObject().get("key").getAsString();
		if (key != null)
			for (var w : Offsite.service().recipe(owner, stock, key).getAsJsonArray("ways"))
				if (w.getAsJsonObject().get("id").getAsString().equals(recipe))
					return w.getAsJsonObject();
		return null;
	}

	/** What Mechanical Crafters would make of the packages waiting here, once a Re-Packager has sorted them. */
	private static Map<Item, Integer> crafted(GameTestHelper t) {
		PackagerBlockEntity packager = t.getBlockEntity(STOCK_LINK.below());
		List<ItemStack> boxes = new ArrayList<>(List.of(packager.heldBox));
		packager.queuedExitingPackages.forEach(b -> boxes.add(b.stack));
		packager.queuedExitingPackages.clear();
		packager.heldBox = ItemStack.EMPTY;
		PackageRepackageHelper helper = new PackageRepackageHelper();
		int complete = -1;
		for (ItemStack box : boxes) {
			// Order numbers can be anything but -1, negative ones included.
			int order = helper.addPackageFragment(box);
			if (order != -1)
				complete = order;
		}
		Map<Item, Integer> made = new HashMap<>();
		for (BigItemStack box : helper.repack(complete, t.getLevel().random)) {
			var order = PackageItem.getOrderContext(box.stack);
			t.assertTrue(PackageOrderWithCrafts.hasCraftingInformation(order), "every package is one craft");
			var grid = CraftingInput.of(3, 3, order.getCraftingInformation().stream().map(s -> s.stack).toList());
			ItemStack result = t.getLevel().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, t.getLevel()).orElseThrow()
				.value().assemble(grid, t.getLevel().registryAccess());
			made.merge(result.getItem(), result.getCount() * box.count, Integer::sum);
		}
		return made;
	}

	@GameTest(template = "empty")
	public static void oneItemIsNeverCountedTwice(GameTestHelper t) {
		// Any planks, and oak planks: the picky one has to get the oak.
		var recipe = new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(Items.STICK),
			NonNullList.of(Ingredient.EMPTY, Ingredient.of(ItemTags.PLANKS), Ingredient.of(Items.OAK_PLANKS)));
		ResourceLocation id = ResourceLocation.withDefaultNamespace("test");
		var entry = new Recipes(List.of(new RecipeHolder<>(id, recipe)), t.getLevel().registryAccess()).get(id).orElseThrow();
		BigItemStack oak = new BigItemStack(new ItemStack(Items.OAK_PLANKS), 3);
		BigItemStack birch = new BigItemStack(new ItemStack(Items.BIRCH_PLANKS), 2);
		t.assertTrue(Recipes.plan(entry, Recipes.options(entry, List.of(oak)), 2) == null, "3 oak can't be 4");
		t.assertTrue(Recipes.plan(entry, Recipes.options(entry, List.of(oak)), 1) != null, "but they can be 2");
		t.assertTrue(Recipes.plan(entry, Recipes.options(entry, List.of(birch)), 1) == null, "birch isn't oak");
		var plan = Recipes.plan(entry, Recipes.options(entry, List.of(oak, birch)), 2);
		t.assertTrue(plan != null, "oak and birch");
		same(t, 4, plan.items().stream().mapToInt(OffsiteData.OrderItem::count).sum(), "sent");
		t.succeed();
	}

	@GameTest(template = "empty", timeoutTicks = 200)
	public static void recipesSendTheirIngredients(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		warehouse(t);
		BarrelBlockEntity barrel = t.getBlockEntity(STOCK_LINK.below(2));
		barrel.clearContent();
		barrel.setItem(0, new ItemStack(Items.OAK_PLANKS, 20));
		barrel.setItem(1, new ItemStack(Items.BIRCH_PLANKS, 7));
		barrel.setItem(2, new ItemStack(Items.STICK, 64));
		barrel.setItem(3, new ItemStack(Items.COPPER_INGOT, 5));
		barrel.setItem(4, new ItemStack(Items.FLINT, 3));
		barrel.setItem(5, new ItemStack(Items.IRON_INGOT, 2));
		barrel.setItem(6, new ItemStack(Items.GRAVEL, 9));
		ResourceLocation pickaxe = ResourceLocation.withDefaultNamespace("wooden_pickaxe");
		t.startSequence().thenIdle(30)
			.thenExecute(() -> {
				add(t, owner, STOCK_LINK);
				OffsiteService service = Offsite.service();
				UUID stock = firstId(owner, "stocks");

				t.assertTrue(service.findRecipes(UUID.randomUUID(), stock, "chest") == null, "stranger searches");
				t.assertTrue(service.recipe(UUID.randomUUID(), stock, "x") == null, "stranger looks");
				same(t, 0, service.findRecipes(owner, stock, " ").getAsJsonArray("found").size(), "nothing typed");
				var found = service.findRecipes(owner, stock, " CHEST").getAsJsonArray("found");
				same(t, "Chest", found.get(0).getAsJsonObject().get("name").getAsString(), "best match first");
				t.assertTrue(found.get(0).getAsJsonObject().get("can").getAsBoolean(), "can make a chest");
				t.assertFalse(service.findRecipes(owner, stock, "ender chest").getAsJsonArray("found").get(0).getAsJsonObject().get("can").getAsBoolean(), "but no ender chest");

				JsonObject way = way(owner, stock, Items.WOODEN_PICKAXE, "minecraft:wooden_pickaxe");
				same(t, "Crafting", way.get("kind").getAsString(), "kind");
				same(t, 9, way.get("most").getAsInt(), "27 planks make 9");
				t.assertTrue(way.get("grid").getAsBoolean(), "made on a grid");
				same(t, 2, way.getAsJsonArray("needs").size(), "planks and sticks");
				JsonObject planks = way.getAsJsonArray("needs").get(0).getAsJsonObject();
				same(t, "3 of 27 Oak Planks", planks.get("per").getAsInt() + " of " + planks.get("have").getAsInt() + " " + planks.get("name").getAsString(), "planks");
				t.assertTrue(planks.get("choice").getAsBoolean(), "any planks");

				JsonObject brass = way(owner, stock, AllItems.BRASS_INGOT.get(), "create:mixing/brass_ingot");
				same(t, "Mixing", brass.get("kind").getAsString(), "machine recipes too");
				same(t, "a heated Blaze Burner", brass.getAsJsonArray("extras").get(0).getAsString(), "heat");
				same(t, 0, brass.get("most").getAsInt(), "no zinc");
				t.assertFalse(brass.get("grid").getAsBoolean(), "not made on a grid");
				t.assertTrue(way(owner, stock, Items.FLINT, "create:milling/gravel") != null, "gravel always mills to flint");
				t.assertTrue(way(owner, stock, Items.CLAY_BALL, "create:splashing/sand") == null, "a lucky drop isn't a recipe");

				same(t, OrderResult.GONE, service.orderRecipe(UUID.randomUUID(), stock, pickaxe, 1, "Home"), "stranger");
				same(t, OrderResult.GONE, service.orderRecipe(owner, stock, ResourceLocation.withDefaultNamespace("nope"), 1, "Home"), "no such recipe");
				same(t, OrderResult.BAD_ORDER, service.orderRecipe(owner, stock, pickaxe, 0, "Home"), "none");
				same(t, OrderResult.BAD_ORDER, service.orderRecipe(owner, stock, pickaxe, 1, " "), "no address");
				same(t, OrderResult.NOT_ENOUGH, service.orderRecipe(owner, stock, pickaxe, 10, "Home"), "one too many");
				same(t, OrderResult.NOT_ENOUGH, service.orderRecipe(owner, stock, pickaxe, Integer.MAX_VALUE, "Home"), "silly amount");
				LogisticsNetwork network = network(t);
				network.locked = true;
				network.owner = UUID.randomUUID();
				same(t, OrderResult.LOCKED, service.orderRecipe(owner, stock, pickaxe, 1, "Home"), "locked");
				t.assertTrue(service.findRecipes(owner, stock, "chest") == null, "locked search");
				network.locked = false;
				same(t, 27, barrel.countItem(Items.OAK_PLANKS) + barrel.countItem(Items.BIRCH_PLANKS), "refused orders take nothing");

				same(t, OrderResult.SENT, service.orderRecipe(owner, stock, pickaxe, 8, "Home"), "8 pickaxes");
				same(t, 3, barrel.countItem(Items.OAK_PLANKS) + barrel.countItem(Items.BIRCH_PLANKS), "planks left");
				same(t, 48, barrel.countItem(Items.STICK), "sticks left");
				same(t, "Home", PackageItem.getAddress(t.<PackagerBlockEntity>getBlockEntity(STOCK_LINK.below()).heldBox), "address");
				same(t, Map.of(Items.WOODEN_PICKAXE, 8), crafted(t), "crafts, one of them from mixed planks");
			})
			.thenIdle(5)
			.thenExecute(() -> {
				OffsiteService service = Offsite.service();
				UUID stock = firstId(owner, "stocks");
				// One row high, one column wide, and without a shape.
				same(t, OrderResult.SENT, service.orderRecipe(owner, stock, ResourceLocation.withDefaultNamespace("birch_pressure_plate"), 1, "Home"), "row");
				same(t, Map.of(Items.BIRCH_PRESSURE_PLATE, 1), crafted(t), "row made");
				same(t, OrderResult.SENT, service.orderRecipe(owner, stock, ResourceLocation.withDefaultNamespace("lightning_rod"), 1, "Home"), "column");
				same(t, Map.of(Items.LIGHTNING_ROD, 1), crafted(t), "column made");
				same(t, OrderResult.SENT, service.orderRecipe(owner, stock, ResourceLocation.withDefaultNamespace("flint_and_steel"), 2, "Home"), "no shape");
				same(t, Map.of(Items.FLINT_AND_STEEL, 2), crafted(t), "no shape made");
				same(t, OrderResult.SENT, service.orderRecipe(owner, stock, ResourceLocation.parse("create:milling/gravel"), 9, "Mill"), "machine recipe");
				PackagerBlockEntity packager = t.getBlockEntity(STOCK_LINK.below());
				t.assertFalse(PackageOrderWithCrafts.hasCraftingInformation(PackageItem.getOrderContext(packager.heldBox)), "has no crafting pattern");
				same(t, 0, barrel.countItem(Items.GRAVEL), "gravel sent");
			})
			.thenSucceed();
	}

	private static String key(UUID owner, String name) {
		for (var item : Offsite.service().stock(owner, firstId(owner, "stocks")).getAsJsonArray("items"))
			if (item.getAsJsonObject().get("name").getAsString().equals(name))
				return item.getAsJsonObject().get("key").getAsString();
		throw new IllegalStateException("no " + name);
	}

	@GameTest(template = "empty", timeoutTicks = 200)
	public static void ordersBecomeAddressedPackages(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		warehouse(t);
		t.startSequence().thenIdle(30)
			.thenExecute(() -> {
				add(t, owner, STOCK_LINK);
				OffsiteService service = Offsite.service();
				UUID id = firstId(owner, "stocks");
				OrderLine diamonds = new OrderLine(key(owner, "Diamond"), 65);
				OrderLine cogs = new OrderLine(key(owner, "Cogwheel"), 3);
				String longest = "a".repeat(25);

				same(t, OrderResult.GONE, service.order(UUID.randomUUID(), id, List.of(diamonds), "Home"), "stranger");
				same(t, OrderResult.BAD_ORDER, service.order(owner, id, List.of(), "Home"), "empty order");
				same(t, OrderResult.BAD_ORDER, service.order(owner, id, List.of(diamonds), "  "), "no address");
				same(t, OrderResult.BAD_ORDER, service.order(owner, id, List.of(diamonds), longest + "a"), "26 letter address");
				same(t, OrderResult.BAD_ORDER, service.order(owner, id, List.of(diamonds, diamonds), "Home"), "same item twice");
				same(t, OrderResult.BAD_ORDER, service.order(owner, id, List.of(new OrderLine(diamonds.key(), 0)), "Home"), "none");
				same(t, OrderResult.BAD_ORDER, service.order(owner, id, List.of(new OrderLine(diamonds.key(), -5)), "Home"), "less than none");
				same(t, OrderResult.NOT_ENOUGH, service.order(owner, id, List.of(cogs, new OrderLine(diamonds.key(), 71)), "Home"), "one too many");
				same(t, OrderResult.NOT_ENOUGH, service.order(owner, id, List.of(new OrderLine("minecraft:dirt#0", 1)), "Home"), "not in stock");
				LogisticsNetwork network = network(t);
				network.locked = true;
				network.owner = UUID.randomUUID();
				same(t, OrderResult.LOCKED, service.order(owner, id, List.of(diamonds), "Home"), "locked");
				network.locked = false;

				BarrelBlockEntity barrel = t.getBlockEntity(STOCK_LINK.below(2));
				same(t, 70, barrel.countItem(Items.DIAMOND), "refused orders take nothing");
				PackagerBlockEntity packager = t.getBlockEntity(STOCK_LINK.below());
				t.assertTrue(packager.heldBox.isEmpty() && packager.queuedExitingPackages.isEmpty(), "and make no packages");

				same(t, OrderResult.SENT, service.order(owner, id, List.of(diamonds, cogs), " " + longest + " "), "good order");
				same(t, 5, barrel.countItem(Items.DIAMOND), "diamonds left");
				same(t, 0, barrel.countItem(AllBlocks.COGWHEEL.asItem()), "cogwheels left");
				int packed = 0;
				List<ItemStack> boxes = new ArrayList<>(List.of(packager.heldBox));
				packager.queuedExitingPackages.forEach(b -> boxes.add(b.stack));
				for (ItemStack box : boxes) {
					same(t, longest, PackageItem.getAddress(box), "address");
					var contents = PackageItem.getContents(box);
					for (int i = 0; i < contents.getSlots(); i++)
						packed += contents.getStackInSlot(i).getCount();
				}
				same(t, 68, packed, "items packed");
			})
			// Create's cached summary would still be wrong here.
			.thenIdle(5)
			.thenExecute(() -> {
				UUID id = firstId(owner, "stocks");
				OffsiteService service = Offsite.service();
				BarrelBlockEntity barrel = t.getBlockEntity(STOCK_LINK.below(2));
				PackagerBlockEntity packager = t.getBlockEntity(STOCK_LINK.below());
				OrderLine diamond = new OrderLine(key(owner, "Diamond"), 1);
				for (int i = 0; i < 50; i++)
					packager.queuedExitingPackages.add(new BigItemStack(new ItemStack(Items.STONE), 1));
				same(t, 5, count(service.stock(owner, id), "Diamond"), "stock list afterwards");
				same(t, OrderResult.BUSY, service.order(owner, id, List.of(diamond), "Home"), "backed up");
				same(t, 5, barrel.countItem(Items.DIAMOND), "busy takes nothing");
				packager.queuedExitingPackages.clear();
				packager.heldBox = ItemStack.EMPTY;
			})
			.thenSucceed();
	}

	/** Shulker boxes ship one to a package, and Create would drop everything after package 100. */
	@GameTest(template = "empty", timeoutTicks = 200)
	public static void ordersThatNeedTooManyPackagesAreRefused(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		warehouse(t);
		BlockPos barrelPos = STOCK_LINK.below(2);
		t.setBlock(barrelPos, AllBlocks.CREATIVE_CRATE.getDefaultState());
		t.runAfterDelay(3, () -> {
			BlockEntityBehaviour.get(t.getLevel(), t.absolutePos(barrelPos), FilteringBehaviour.TYPE)
				.setFilter(new ItemStack(Items.SHULKER_BOX));
		});
		t.startSequence().thenIdle(40)
			.thenExecute(() -> {
				add(t, owner, STOCK_LINK);
				UUID id = firstId(owner, "stocks");
				String shulker = key(owner, "Shulker Box");
				same(t, OrderResult.TOO_BIG, Offsite.service().order(owner, id, List.of(new OrderLine(shulker, 101)), "Home"), "101 packages");
				same(t, OrderResult.SENT, Offsite.service().order(owner, id, List.of(new OrderLine(shulker, 100)), "Home"), "100 packages");
				PackagerBlockEntity packager = t.getBlockEntity(STOCK_LINK.below());
				same(t, 99, packager.queuedExitingPackages.size(), "packages behind the first");
				packager.queuedExitingPackages.clear();
				packager.heldBox = ItemStack.EMPTY;
			})
			.thenSucceed();
	}

	@GameTest(template = "empty")
	public static void ownersSeeTheirTrains(GameTestHelper t) {
		UUID owner = UUID.randomUUID();
		Train train = new Train(UUID.randomUUID(), owner, null, List.of(), List.of(), false,
			net.minecraft.network.chat.Component.literal("Ore Express"), TrainIconType.getDefault(), 0);
		GlobalStation station = new GlobalStation();
		station.name = "Smelter";
		train.navigation.destination = station;
		train.navigation.distanceToDestination = 120.4;
		train.speed = -0.5;
		Create.RAILWAYS.trains.put(train.id, train);
		try {
			JsonArray trains = state(owner).getAsJsonArray("trains");
			same(t, 1, trains.size(), "owner sees");
			JsonObject json = trains.get(0).getAsJsonObject();
			same(t, "Ore Express", json.get("name").getAsString(), "name");
			same(t, "Smelter", json.get("to").getAsString(), "destination");
			same(t, 120, json.get("distance").getAsInt(), "distance");
			same(t, 10.0, json.get("speed").getAsDouble(), "speed");
			same(t, "none", json.get("schedule").getAsString(), "schedule");
			same(t, 0, state(UUID.randomUUID()).getAsJsonArray("trains").size(), "stranger sees");
		} finally {
			Create.RAILWAYS.trains.remove(train.id);
		}
		t.succeed();
	}

	private static LogisticsNetwork network(GameTestHelper t) {
		return Create.LOGISTICS.logisticsNetworks.get(
			BlockEntityBehaviour.get(t.getLevel(), t.absolutePos(STOCK_LINK), LogisticallyLinkedBehaviour.TYPE).freqId);
	}

	// Over real HTTP

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	/** As a reverse proxy would pass it on. */
	private static HttpResponse<String> linkFrom(String caller, String code) {
		try {
			return HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + Offsite.web().port() + "/api/link"))
				.header("X-Real-IP", caller).POST(HttpRequest.BodyPublishers.ofString("{\"code\":\"" + code + "\"}")).build(),
				HttpResponse.BodyHandlers.ofString());
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}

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
		OffsiteConfig.OPERATORS_ONLY.set(true);
		receiver(t, LINK, Items.AMETHYST_SHARD, Items.STICK);
		CompletableFuture<?>[] done = new CompletableFuture<?>[1];
		t.startSequence().thenIdle(12)
			.thenExecute(() -> {
				add(t, op.getId(), LINK);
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

		for (int i = 0; i < Pairing.MAX_FAILURES; i++)
			status(403, linkFrom("203.0.113.9", "WRONG"), "stranger guesses");
		status(429, linkFrom("203.0.113.9", "WRONG"), "stranger guesses too much");
		status(403, linkFrom("203.0.113.10", "WRONG"), "someone else can still try");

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
		if (switches.size() != 1 || !switches.get(0).getAsJsonObject().get("name").getAsString().equals("Amethyst Shard + Stick"))
			throw new IllegalStateException("wrong switches " + switches);

		status(400, http("/api/switch", token, "{\"id\":\"" + id + "\",\"on\":\"true\"}"), "on as text");
		status(400, http("/api/switch", token, "{\"id\":\"nope\",\"on\":true}"), "bad id");
		status(404, http("/api/switch", token, "{\"id\":\"" + UUID.randomUUID() + "\",\"on\":true}"), "unknown id");
		status(404, http("/api/stock", token, "{\"id\":\"" + id + "\"}"), "a switch is not a stock list");
		status(404, http("/api/other", token, null), "unknown path");
		status(400, http("/api/icons", token, "{}"), "icons without ids");
		HttpResponse<String> icons = http("/api/icons", token, "{\"ids\":[\"../secret\",{},5]}");
		status(200, icons, "unknown icons");
		if (!icons.body().equals("{}"))
			throw new IllegalStateException("wrong icons " + icons.body());
		status(400, http("/api/order", token, "{\"id\":\"" + id + "\",\"address\":\"Home\"}"), "order without items");
		status(400, http("/api/order", token, "{\"id\":\"" + id + "\",\"address\":\"Home\",\"items\":[{\"key\":\"a\",\"count\":1.5}]}"), "half an item");
		status(400, http("/api/order", token, "{\"id\":\"" + id + "\",\"address\":\"Home\",\"items\":[{\"key\":\"a\",\"count\":99999999999}]}"), "huge order");
		status(404, http("/api/order", token, "{\"id\":\"" + id + "\",\"address\":\"Home\",\"items\":[{\"key\":\"a\",\"count\":1}]}"), "order from a switch");
		status(400, http("/api/sensor", token, "{\"id\":\"" + id + "\"}"), "sensor or not?");
		status(404, http("/api/sensor", token, "{\"id\":\"" + UUID.randomUUID() + "\",\"sensor\":true}"), "unknown sensor");
		status(400, http("/api/alert", token, "{\"id\":\"" + id + "\",\"key\":\"a\",\"min\":1.5}"), "half a minimum");
		status(404, http("/api/alert", token, "{\"id\":\"" + id + "\",\"key\":\"a\",\"min\":5}"), "alert on a switch");
		status(404, http("/api/address/remove", token, "{\"address\":\"Nowhere\"}"), "unknown address");
		status(404, http("/api/saved/send", token, "{\"id\":\"" + id + "\"}"), "a switch is not a saved order");
		status(400, http("/api/saved/add", token, "{\"id\":\"" + id + "\",\"name\":\"x\",\"address\":\"Home\"}"), "saved without items");
		status(404, http("/api/train", token, "{\"id\":\"" + id + "\",\"paused\":true}"), "no such train");
		status(400, http("/api/train", token, "{\"id\":\"" + id + "\"}"), "pause or not?");
		status(200, http("/sw.js", null, null), "service worker");
		status(400, http("/api/push/on", token, "{\"endpoint\":\"https://192.168.1.1/x\",\"key\":\"a\",\"auth\":\"b\"}"), "push to the home network");
		status(400, http("/api/push/on", token, "{\"endpoint\":\"https://fcm.googleapis.com/x\",\"key\":\"a\",\"auth\":\"b\"}"), "push with bad keys");
		status(200, http("/api/push/off", token, "{}"), "push off");
		if (!http("/api/state", token, null).body().contains("\"on\":false,\"address\""))
			throw new IllegalStateException("push should be off");
		String nowhere = "{\"id\":\"" + UUID.randomUUID() + "\",\"query\":\"chest\",\"key\":\"x\",\"address\":\"Home\",\"times\":1,\"recipe\":\"";
		status(404, http("/api/recipes", token, nowhere + "a\"}"), "recipes of no list");
		status(404, http("/api/recipe", token, nowhere + "a\"}"), "recipe of no list");
		status(404, http("/api/recipe/order", token, nowhere + "minecraft:chest\"}"), "order from no list");
		status(400, http("/api/recipe/order", token, nowhere + "Not A Recipe\"}"), "bad recipe name");
		status(401, http("/api/recipes", null, nowhere + "a\"}"), "recipes without a phone");
		status(404, http("/api/share", token, "{\"player\":\"" + UUID.randomUUID() + "\",\"on\":true}"), "share with a stranger");
		status(400, http("/api/share", token, "{\"player\":\"" + UUID.randomUUID() + "\"}"), "share or not?");
		status(200, http("/api/share/leave", token, "{\"player\":\"" + UUID.randomUUID() + "\"}"), "leave nothing");
		status(400, http("/api/rename", token, "{\"id\":\"" + id + "\",\"name\":\"\"}"), "blank name");
		status(200, http("/api/rename", token, "{\"id\":\"" + id + "\",\"name\":\"Gate\"}"), "rename");
		status(404, http("/api/remove", token, "{\"id\":\"" + UUID.randomUUID() + "\"}"), "remove unknown");
		status(200, http("/api/switch", token, "{\"id\":\"" + id + "\",\"on\":true}"), "switch on");

		status(200, http("/api/unlink", token, "{}"), "unlink");
		status(401, http("/api/state", token, null), "after unlinking");
	}
}
