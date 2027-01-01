package dev.krazyphish.offsite;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.Create;
import com.simibubi.create.content.equipment.clipboard.ClipboardBlockEntity;
import com.simibubi.create.content.equipment.clipboard.ClipboardEntry;
import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.box.PackageItem;
import com.simibubi.create.content.logistics.packager.InventorySummary;
import com.simibubi.create.content.logistics.packager.PackagingRequest;
import com.simibubi.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour;
import com.simibubi.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour.RequestType;
import com.simibubi.create.content.logistics.packagerLink.LogisticsManager;
import com.simibubi.create.content.logistics.packagerLink.LogisticsNetwork;
import com.simibubi.create.content.logistics.stockTicker.PackageOrder;
import com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts;
import com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts.CraftingEntry;
import com.simibubi.create.content.redstone.link.IRedstoneLinkable;
import com.simibubi.create.content.redstone.link.LinkBehaviour;
import com.simibubi.create.content.redstone.link.RedstoneLinkBlockEntity;
import com.simibubi.create.content.redstone.link.RedstoneLinkNetworkHandler.Frequency;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;

import dev.krazyphish.offsite.OffsiteData.Alert;
import dev.krazyphish.offsite.OffsiteData.OrderItem;
import dev.krazyphish.offsite.OffsiteData.SavedOrder;
import dev.krazyphish.offsite.OffsiteData.Share;
import dev.krazyphish.offsite.OffsiteData.StockView;
import net.createmod.catnip.data.Couple;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.network.PacketDistributor;

/** The actual features. Main thread only, except {@link #pairing}. */
public class OffsiteService {
	public static final int MAX_NAME_LENGTH = 32;

	/** As many as Create's own order screen. */
	public static final int MAX_ORDER_LINES = 9;
	/** Create's packager silently drops whatever is left of an order after this many. */
	public static final int MAX_ORDER_PACKAGES = 100;
	/** What fits in the Stock Keeper's address box. */
	public static final int MAX_ADDRESS_LENGTH = 25;

	public enum AddResult {
		SWITCH, SENSOR, STOCK, RETUNED, ALREADY_ADDED, NOTHING_THERE, NO_FREQUENCY, LOCKED
	}

	/** The name is what it is called on the phone, or empty if nothing was added. */
	public record Added(AddResult result, String name) {}

	public enum RenameResult {
		OK, GONE, BAD_NAME, NAME_TAKEN
	}

	public enum OrderResult {
		SENT, GONE, LOCKED, BAD_ORDER, TOO_BIG, NOT_ENOUGH, BUSY
	}

	/** Per stock list. Plenty, and keeps the phone's regular check cheap. */
	public static final int MAX_ALERTS = 100;
	public static final int MAX_ALERT_AMOUNT = 1_000_000;

	public static final int MAX_ADDRESSES = 200;
	public static final int MAX_SHARES = 50;
	public static final int MAX_FOUND_RECIPES = 40;
	public static final int MAX_WAYS = 20;
	/** Per stock list. */
	public static final int MAX_SAVED_ORDERS = 50;

	public enum SaveResult {
		OK, GONE, BAD_ORDER, BAD_NAME, NAME_TAKEN, TOO_MANY
	}

	/** How many addresses were new, were there already, or didn't fit. */
	public record AddedAddresses(int added, int known, int skipped) {}

	public enum AlertResult {
		OK, GONE, BAD_AMOUNT, TOO_MANY
	}

	public record OrderLine(String key, int count) {}

	public final MinecraftServer server;
	/** Null until someone looks for one. */
	private Recipes recipes;
	public final Pairing<GameProfile> pairing = new Pairing<>(System::currentTimeMillis);
	public final Icons<ItemStack> icons;
	/** Replaceable for tests. */
	public LowStockWatch lowStock;
	private final OffsiteData data;

	public OffsiteService(MinecraftServer server) {
		this.server = server;
		this.data = OffsiteData.get(server);
		this.icons = new Icons<>(server.getWorldPath(LevelResource.ROOT).resolve("offsite_icons"), System::currentTimeMillis);
		this.lowStock = new LowStockWatch(data, System::currentTimeMillis, owner -> !pushPhones(owner).isEmpty(), this::notifyLow);
		data.switches.stream().map(PhoneSwitch::link).filter(Objects::nonNull).distinct().toList().forEach(this::agree);
	}

	public boolean mayUse(GameProfile player) {
		return !OffsiteConfig.OPERATORS_ONLY.get() || server.getProfilePermissions(player) >= 2;
	}

	private static final int LOW_STOCK_INTERVAL = 100;

	void everyHalfSecond() {
		followLinks();
		if (server.getTickCount() % LOW_STOCK_INTERVAL == 0)
			lowStock.check();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			List<OffsiteNetwork.WantedIcon> batch = icons.nextBatch(player.getUUID()).stream()
				.map(w -> new OffsiteNetwork.WantedIcon(w.id(), w.item())).toList();
			if (!batch.isEmpty() && player.connection.hasChannel(OffsiteNetwork.IconRequest.TYPE))
				PacketDistributor.sendToPlayer(player, new OffsiteNetwork.IconRequest(batch));
		}
	}

	// Phones

	/** Swaps a code for a login token, or null if the code is no good. */
	public String linkPhone(String code, String caller) {
		GameProfile player = pairing.redeem(code, caller);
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
		data.pushTargets.remove(Pairing.hash(token));
		data.setDirty();
	}

	public int phoneCount(UUID player) {
		return (int) data.phones.values().stream().filter(p -> p.getId().equals(player)).count();
	}

	public int unlinkAllPhones(UUID player) {
		int before = data.phones.size();
		data.phones.values().removeIf(p -> p.getId().equals(player));
		data.pushTargets.keySet().retainAll(data.phones.keySet());
		data.setDirty();
		return before - data.phones.size();
	}

	// Notifications

	/** What the phone needs to turn them on, and whether it did. */
	JsonObject pushInfo(String token) {
		JsonObject json = new JsonObject();
		json.addProperty("key", data.pushIdentity().publicText());
		json.addProperty("on", data.pushTargets.containsKey(Pairing.hash(token)));
		json.addProperty("address", OffsiteConfig.PUBLIC_ADDRESS.get().strip());
		return json;
	}

	/** False if the target isn't a browser's own push service, or its keys are no good. */
	public boolean subscribe(String token, WebPush.Target target) {
		if (!WebPush.isService(target.endpoint())
			|| !push(Pairing.hash(token), target, "Notifications are on", "You'll hear from us when something runs low."))
			return false;
		data.pushTargets.put(Pairing.hash(token), target);
		data.setDirty();
		return true;
	}

	public void unsubscribe(String token) {
		if (data.pushTargets.remove(Pairing.hash(token)) != null)
			data.setDirty();
	}

	/** The owner's phones, and those of everyone the owner shares with. */
	public List<String> pushPhones(UUID owner) {
		return data.pushTargets.keySet().stream().filter(hash -> {
			GameProfile player = data.phones.get(hash);
			return player != null && mayUse(player) && circle(player.getId()).anyMatch(owner::equals);
		}).toList();
	}

	private void notifyLow(UUID owner, List<LowStockWatch.Low> news) {
		String title = news.size() == 1 ? news.get(0).item() + " is running low" : news.size() + " items are running low";
		String body = news.size() == 1 ? news.get(0).count() + " left in " + news.get(0).list()
			: news.stream().map(l -> l.item() + ": " + l.count()).collect(Collectors.joining(", "));
		for (String phone : pushPhones(owner))
			push(phone, data.pushTargets.get(phone), title, body);
	}

	/** Returns once the message is on its way. False if it can't even be written. */
	private boolean push(String phone, WebPush.Target target, String title, String body) {
		JsonObject json = new JsonObject();
		json.addProperty("title", title);
		json.addProperty("body", shorten(body, WebPush.MAX_TEXT / 4));
		String contact = OffsiteConfig.PUBLIC_ADDRESS.get().strip();
		if (!contact.startsWith("https://"))
			contact = "https://github.com/Krazyphishify/create-offsite";
		try {
			WebPush.send(target, data.pushIdentity(), contact, json.toString()).whenComplete((status, error) -> {
				if (error != null)
					Offsite.LOGGER.warn("Could not reach a phone's push service: {}", error.toString());
				else if (status == 404 || status == 410)
					// The phone turned them off, or is gone.
					server.execute(() -> {
						if (data.pushTargets.remove(phone, target))
							data.setDirty();
					});
				else if (status >= 300)
					Offsite.LOGGER.warn("A phone's push service refused a notification with status {}", status);
			});
			return true;
		} catch (GeneralSecurityException e) {
			return false;
		}
	}

	// Setting up

	public static boolean canAdd(BlockGetter level, BlockPos pos) {
		return BlockEntityBehaviour.get(level, pos, LinkBehaviour.TYPE) != null
			|| BlockEntityBehaviour.get(level, pos, LogisticallyLinkedBehaviour.TYPE) != null;
	}

	public Added add(UUID owner, ServerLevel level, BlockPos pos) {
		LinkBehaviour link = BlockEntityBehaviour.get(level, pos, LinkBehaviour.TYPE);
		if (link != null)
			return addSwitch(owner, level, pos, link);

		LogisticallyLinkedBehaviour stock = BlockEntityBehaviour.get(level, pos, LogisticallyLinkedBehaviour.TYPE);
		if (stock == null)
			return new Added(AddResult.NOTHING_THERE, "");
		if (lockedFor(owner, Create.LOGISTICS.logisticsNetworks.get(stock.freqId)))
			return new Added(AddResult.LOCKED, "");
		Optional<StockView> existing = stocks(owner).filter(s -> s.network().equals(stock.freqId)).findFirst();
		if (existing.isPresent())
			return new Added(AddResult.ALREADY_ADDED, existing.get().name());
		String name = freeName(owner, "Stock");
		data.stocks.add(new StockView(UUID.randomUUID(), owner, name, stock.freqId));
		data.setDirty();
		return new Added(AddResult.STOCK, name);
	}

	private Added addSwitch(UUID owner, ServerLevel level, BlockPos pos, LinkBehaviour link) {
		Couple<Frequency> key = link.getNetworkKey();
		ItemStack first = key.getFirst().getStack();
		ItemStack second = key.getSecond().getStack();
		// Every untuned link shares this channel, so a switch on it would trip all of them.
		if (first.isEmpty() && second.isEmpty())
			return new Added(AddResult.NO_FREQUENCY, "");

		GlobalPos where = GlobalPos.of(level.dimension(), pos);
		UUID mark = mark(link);
		Optional<PhoneSwitch> existing = switches(owner).filter(s -> mark.equals(s.link())).findFirst()
			.or(() -> switches(owner).filter(s -> s.pos().equals(where)).findFirst());
		if (existing.isPresent()) {
			PhoneSwitch old = existing.get();
			boolean retuned = !old.getNetworkKey().equals(key);
			old.setLink(mark);
			move(old, where, key);
			// It's still the same link for anyone else who has it.
			onLink(mark).forEach(s -> move(s, where, key));
			agree(mark);
			return new Added(retuned ? AddResult.RETUNED : AddResult.ALREADY_ADDED, old.name());
		}

		String name = freeName(owner, Stream.of(first, second).filter(s -> !s.isEmpty())
			.map(s -> s.getHoverName().getString()).collect(Collectors.joining(" + ")));
		onLink(mark).forEach(s -> move(s, where, key));
		PhoneSwitch added = new PhoneSwitch(UUID.randomUUID(), owner, name, where, mark, key, false, !link.isListening());
		data.switches.add(added);
		agree(mark);
		data.setDirty();
		Create.REDSTONE_LINK_NETWORK_HANDLER.addToNetwork(level, added);
		return new Added(added.isSensor() ? AddResult.SENSOR : AddResult.SWITCH, name);
	}

	/** Shortens the name to fit, and numbers it if it is already in use. */
	private String freeName(UUID owner, String wanted) {
		String name = shorten(wanted, MAX_NAME_LENGTH);
		for (int i = 2; isTaken(owner, name, null); i++) {
			String suffix = " " + i;
			name = shorten(wanted, MAX_NAME_LENGTH - suffix.length()) + suffix;
		}
		return name;
	}

	private static String shorten(String text, int length) {
		return text.length() <= length ? text : text.substring(0, length).strip();
	}

	private boolean isTaken(UUID owner, String name, UUID except) {
		return switches(owner).anyMatch(s -> !s.id.equals(except) && s.name().equalsIgnoreCase(name))
			|| stocks(owner).anyMatch(s -> !s.id().equals(except) && s.name().equalsIgnoreCase(name));
	}

	public RenameResult rename(UUID owner, UUID id, String rawName) {
		String name = rawName.strip();
		if (name.isEmpty() || name.length() > MAX_NAME_LENGTH)
			return RenameResult.BAD_NAME;
		Optional<PhoneSwitch> found = findSwitch(owner, id);
		Optional<StockView> stock = findStock(owner, id);
		Optional<SavedOrder> order = findSaved(owner, id);
		if (order.isPresent()) {
			if (isSavedNameTaken(order.get().stock(), name, id))
				return RenameResult.NAME_TAKEN;
			data.savedOrders.replaceAll(o -> o.id().equals(id) ? new SavedOrder(id, o.stock(), name, o.address(), o.items()) : o);
			data.setDirty();
			return RenameResult.OK;
		}
		if (found.isEmpty() && stock.isEmpty())
			return RenameResult.GONE;
		if (isTaken(owner, name, id))
			return RenameResult.NAME_TAKEN;
		found.ifPresent(s -> s.rename(name));
		stock.ifPresent(s -> data.stocks.set(data.stocks.indexOf(s), new StockView(id, owner, name, s.network())));
		data.setDirty();
		return RenameResult.OK;
	}

	/** False if this player has nothing with that id. */
	public boolean remove(UUID owner, UUID id) {
		Optional<PhoneSwitch> found = findSwitch(owner, id);
		if (found.isPresent()) {
			PhoneSwitch removed = found.get();
			data.switches.remove(removed);
			data.setDirty();
			removed.markRemoved();
			ServerLevel level = server.getLevel(removed.pos().dimension());
			if (level != null)
				Create.REDSTONE_LINK_NETWORK_HANDLER.removeFromNetwork(level, removed);
			return true;
		}
		if (findSaved(owner, id).map(data.savedOrders::remove).orElse(false)) {
			data.setDirty();
			return true;
		}
		boolean gone = findStock(owner, id).map(data.stocks::remove).orElse(false);
		if (gone) {
			data.savedOrders.removeIf(o -> o.stock().equals(id));
			data.alerts.removeIf(a -> a.stock().equals(id));
			data.setDirty();
		}
		return gone;
	}

	/** What the settings screen lists. */
	public List<OffsiteNetwork.Entry> entries(UUID owner) {
		return Stream.concat(
			switches(owner).map(s -> new OffsiteNetwork.Entry(s.id, s.name(), false)),
			stocks(owner).map(s -> new OffsiteNetwork.Entry(s.id(), s.name(), true))).toList();
	}

	private Optional<PhoneSwitch> findSwitch(UUID owner, UUID id) {
		return switches(owner).filter(s -> s.id.equals(id)).findFirst();
	}

	private Optional<SavedOrder> findSaved(UUID owner, UUID id) {
		return data.savedOrders.stream().filter(o -> o.id().equals(id) && findStock(owner, o.stock()).isPresent()).findFirst();
	}

	private boolean isSavedNameTaken(UUID stock, String name, UUID except) {
		return data.savedOrders.stream()
			.anyMatch(o -> o.stock().equals(stock) && !o.id().equals(except) && o.name().equalsIgnoreCase(name));
	}

	private Optional<StockView> findStock(UUID owner, UUID id) {
		return stocks(owner).filter(s -> s.id().equals(id)).findFirst();
	}

	private Stream<PhoneSwitch> switches(UUID owner) {
		return data.switches.stream().filter(s -> s.owner.equals(owner));
	}

	private Stream<StockView> stocks(UUID owner) {
		return data.stocks.stream().filter(s -> s.owner().equals(owner));
	}

	// Addresses

	/** Takes every address on a clipboard, going by the same lines that Create's own address box suggests. */
	public AddedAddresses addAddresses(UUID owner, ClipboardBlockEntity clipboard) {
		List<String> mine = data.addresses.getOrDefault(owner, List.of());
		Set<String> found = new LinkedHashSet<>();
		for (List<ClipboardEntry> page : ClipboardEntry.readAll(clipboard.components()))
			for (ClipboardEntry entry : page) {
				String line = entry.text.getString();
				if (!entry.checked && line.startsWith("#") && !line.substring(1).isBlank())
					found.add(line.substring(1).trim());
			}

		List<String> all = new ArrayList<>(mine);
		int known = 0;
		int skipped = 0;
		for (String address : found) {
			if (mine.contains(address))
				known++;
			else if (!isAddress(address) || all.size() >= MAX_ADDRESSES)
				skipped++;
			else
				all.add(address);
		}
		if (all.size() > mine.size()) {
			data.addresses.put(owner, all);
			data.setDirty();
		}
		return new AddedAddresses(all.size() - mine.size(), known, skipped);
	}

	/** False if this player has no such address. */
	public boolean removeAddress(UUID owner, String address) {
		List<String> mine = data.addresses.get(owner);
		if (mine == null || !mine.remove(address))
			return false;
		data.setDirty();
		return true;
	}

	private static boolean isAddress(String address) {
		return !address.isEmpty() && address.length() <= MAX_ADDRESS_LENGTH && address.chars().noneMatch(Character::isISOControl);
	}

	// Sharing

	/** Whose things this player may use: their own first, then those of everyone who shares with them. */
	private Stream<UUID> circle(UUID player) {
		return Stream.concat(Stream.of(player),
			data.shares.stream().filter(s -> s.friend().getId().equals(player)).map(s -> s.owner().getId()));
	}

	private Optional<StockView> usableStock(UUID player, UUID id) {
		return circle(player).flatMap(o -> findStock(o, id).stream()).findFirst();
	}

	/** Marks something on this player's phone as a friend's. Those can be used, but not changed. */
	private void addFrom(JsonObject json, UUID viewer, UUID owner) {
		data.shares.stream().filter(s -> s.friend().getId().equals(viewer) && s.owner().getId().equals(owner)).findFirst()
			.ifPresent(s -> json.addProperty("from", s.owner().getName()));
	}

	private Stream<GameProfile> knownPlayers() {
		return Stream.concat(server.getPlayerList().getPlayers().stream().map(ServerPlayer::getGameProfile),
			data.phones.values().stream());
	}

	private JsonObject sharing(GameProfile player) {
		JsonArray with = new JsonArray();
		JsonArray from = new JsonArray();
		Set<UUID> taken = new HashSet<>(Set.of(player.getId()));
		for (Share s : data.shares) {
			if (s.owner().getId().equals(player.getId())) {
				with.add(person(s.friend()));
				taken.add(s.friend().getId());
			}
			if (s.friend().getId().equals(player.getId()))
				from.add(person(s.owner()));
		}
		JsonArray others = new JsonArray();
		knownPlayers().filter(p -> taken.add(p.getId())).forEach(p -> others.add(person(p)));
		JsonObject json = new JsonObject();
		json.add("with", with);
		json.add("from", from);
		json.add("others", others);
		return json;
	}

	private static JsonObject person(GameProfile player) {
		JsonObject json = new JsonObject();
		json.addProperty("id", player.getId().toString());
		json.addProperty("name", player.getName());
		return json;
	}

	/** False if we don't know that player, or there are too many already. */
	public boolean share(GameProfile owner, UUID friend) {
		if (owner.getId().equals(friend))
			return false;
		if (data.shares.stream().anyMatch(s -> s.owner().getId().equals(owner.getId()) && s.friend().getId().equals(friend)))
			return true;
		Optional<GameProfile> found = knownPlayers().filter(p -> p.getId().equals(friend)).findFirst();
		if (found.isEmpty() || data.shares.stream().filter(s -> s.owner().getId().equals(owner.getId())).count() >= MAX_SHARES)
			return false;
		data.shares.add(new Share(owner, found.get()));
		data.setDirty();
		ServerPlayer online = server.getPlayerList().getPlayer(friend);
		if (online != null)
			online.sendSystemMessage(Component.translatable("offsite.shared", owner.getName()).withStyle(ChatFormatting.GOLD));
		return true;
	}

	/** Either of the two can end it. */
	public void unshare(UUID owner, UUID friend) {
		if (data.shares.removeIf(s -> s.owner().getId().equals(owner) && s.friend().getId().equals(friend)))
			data.setDirty();
	}

	// Switches

	private static final String MARK = "OffsiteLink";

	/**
	 * Ships and contraptions pick blocks up and put them down somewhere else, but their saved data goes along.
	 * An id in there lets us recognise the link wherever it ends up.
	 */
	private static UUID mark(LinkBehaviour link) {
		CompoundTag saved = link.blockEntity.getPersistentData();
		if (!saved.hasUUID(MARK)) {
			saved.putUUID(MARK, UUID.randomUUID());
			link.blockEntity.setChanged();
		}
		return saved.getUUID(MARK);
	}

	private static boolean isMarked(LinkBehaviour link, UUID mark) {
		CompoundTag saved = link.blockEntity.getPersistentData();
		return saved.hasUUID(MARK) && saved.getUUID(MARK).equals(mark);
	}

	/** Moves every switch to where its link is now. Links that aren't loaded keep the switch where it was. */
	public void followLinks() {
		for (PhoneSwitch s : data.switches) {
			LinkBehaviour here = linkAt(s.pos());
			if (s.link() == null) {
				// Saved by an older version. Take on the link if it is still there.
				if (here != null && here.getNetworkKey().equals(s.getNetworkKey())) {
					s.setLink(mark(here));
					agree(s.link());
					data.setDirty();
				}
				continue;
			}
			if (here != null && isMarked(here, s.link()))
				continue;
			GlobalPos found = findLink(s);
			if (found != null)
				move(s, found, s.getNetworkKey());
		}
	}

	private LinkBehaviour linkAt(GlobalPos pos) {
		ServerLevel level = server.getLevel(pos.dimension());
		return level == null || !level.isLoaded(pos.pos()) ? null
			: BlockEntityBehaviour.get(level, pos.pos(), LinkBehaviour.TYPE);
	}

	private GlobalPos findLink(PhoneSwitch s) {
		for (ServerLevel level : server.getAllLevels())
			for (IRedstoneLinkable other : Create.REDSTONE_LINK_NETWORK_HANDLER.networksIn(level)
				.getOrDefault(s.getNetworkKey(), Set.of()))
				if (other instanceof LinkBehaviour link && isMarked(link, s.link()) && link.isAlive())
					return GlobalPos.of(level.dimension(), link.getPos());
		return null;
	}

	private void move(PhoneSwitch s, GlobalPos pos, Couple<Frequency> key) {
		if (s.pos().equals(pos) && s.getNetworkKey().equals(key))
			return;
		// Leaving first cuts the power to whatever was only in reach of the old spot.
		ServerLevel from = server.getLevel(s.pos().dimension());
		if (from != null)
			Create.REDSTONE_LINK_NETWORK_HANDLER.removeFromNetwork(from, s);
		s.retarget(pos, key);
		Create.REDSTONE_LINK_NETWORK_HANDLER.addToNetwork(server.getLevel(pos.dimension()), s);
		data.setDirty();
	}

	void attachSwitches(ServerLevel level) {
		for (PhoneSwitch s : data.switches)
			if (s.pos().dimension().equals(level.dimension()))
				Create.REDSTONE_LINK_NETWORK_HANDLER.addToNetwork(level, s);
	}

	/** False if this player has no such switch. */
	public boolean setSwitch(UUID owner, UUID id, boolean on) {
		Optional<PhoneSwitch> found = circle(owner).flatMap(o -> findSwitch(o, id).stream()).findFirst();
		if (found.isEmpty() || found.get().isSensor())
			return false;
		followLinks();
		PhoneSwitch target = found.get();
		target.setOn(on);
		if (target.link() != null)
			onLink(target.link()).filter(s -> !s.isSensor()).forEach(s -> s.setOn(on));
		data.setDirty();
		ServerLevel level = server.getLevel(target.pos().dimension());
		if (level != null)
			Create.REDSTONE_LINK_NETWORK_HANDLER.updateNetworkOf(level, target);
		return true;
	}

	/** Turns a switch into a sensor or back. False if this player has no such thing. */
	public boolean setSensor(UUID owner, UUID id, boolean sensor) {
		Optional<PhoneSwitch> found = findSwitch(owner, id);
		if (found.isEmpty())
			return false;
		PhoneSwitch target = found.get();
		if (target.isSensor() == sensor)
			return true;
		target.setSensor(sensor);
		if (target.link() != null)
			agree(target.link());
		data.setDirty();
		ServerLevel level = server.getLevel(target.pos().dimension());
		if (level != null)
			Create.REDSTONE_LINK_NETWORK_HANDLER.updateNetworkOf(level, target);
		return true;
	}

	private Stream<PhoneSwitch> onLink(UUID mark) {
		return data.switches.stream().filter(s -> mark.equals(s.link()));
	}

	/**
	 * Everyone who added the same link shares one switch. Otherwise yours could say "off" while a friend's keeps the
	 * power on. If they differ, on wins, because that is what the machine has been getting.
	 */
	private void agree(UUID mark) {
		List<PhoneSwitch> same = onLink(mark).filter(s -> !s.isSensor()).toList();
		if (same.stream().anyMatch(PhoneSwitch::isOn))
			same.stream().filter(s -> !s.isOn()).forEach(s -> {
				s.setOn(true);
				data.setDirty();
			});
	}

	/** What the link itself is sending or receiving, whatever else is on its frequency. */
	private static int strength(LinkBehaviour link) {
		if (!link.isListening())
			return link.getTransmittedStrength();
		if (link.blockEntity instanceof RedstoneLinkBlockEntity block)
			return block.getReceivedSignal();
		// Other mods' receivers only show whether they are powered.
		return link.blockEntity.getBlockState().getOptionalValue(BlockStateProperties.POWERED).orElse(false) ? 15 : 0;
	}

	// What the phone sees

	public JsonObject state(GameProfile player) {
		JsonArray switches = new JsonArray();
		JsonArray sensors = new JsonArray();
		Set<UUID> ownLinks = switches(player.getId()).map(PhoneSwitch::link).filter(Objects::nonNull).collect(Collectors.toSet());
		circle(player.getId()).flatMap(this::switches).forEach(s -> {
			boolean own = s.owner.equals(player.getId());
			// A friend's switch for a link you added yourself would only show the same thing twice.
			if (!own && ownLinks.contains(s.link()))
				return;
			ServerLevel level = server.getLevel(s.pos().dimension());
			JsonObject json = new JsonObject();
			json.addProperty("id", s.id.toString());
			json.addProperty("name", s.name());
			addFrom(json, player.getId(), s.owner);
			json.addProperty("loaded", level != null && level.isLoaded(s.pos().pos()));
			if (s.isSensor()) {
				LinkBehaviour link = linkAt(s.pos());
				if (link != null)
					json.addProperty("strength", strength(link));
				sensors.add(json);
				return;
			}
			json.addProperty("on", s.isOn());
			switches.add(json);
		});
		JsonArray stocks = new JsonArray();
		circle(player.getId()).flatMap(this::stocks).forEach(s -> {
			JsonObject json = new JsonObject();
			addFrom(json, player.getId(), s.owner());
			json.addProperty("id", s.id().toString());
			json.addProperty("name", s.name());
			stocks.add(json);
		});
		JsonObject json = new JsonObject();
		json.addProperty("player", player.getName());
		json.add("switches", switches);
		json.add("sensors", sensors);
		JsonArray low = new JsonArray();
		circle(player.getId()).forEach(owner -> addLow(low, owner));
		json.add("low", low);
		JsonArray saved = new JsonArray();
		for (SavedOrder order : data.savedOrders) {
			Optional<StockView> stock = usableStock(player.getId(), order.stock());
			if (stock.isEmpty())
				continue;
			JsonArray items = new JsonArray();
			for (OrderItem item : order.items()) {
				JsonObject line = new JsonObject();
				line.addProperty("name", item.item().getHoverName().getString());
				line.addProperty("count", item.count());
				items.add(line);
			}
			JsonObject o = new JsonObject();
			o.addProperty("id", order.id().toString());
			o.addProperty("stock", order.stock().toString());
			o.addProperty("name", order.name());
			addFrom(o, player.getId(), stock.get().owner());
			o.addProperty("address", order.address());
			o.add("items", items);
			saved.add(o);
		}
		json.add("saved", saved);
		JsonArray addresses = new JsonArray();
		data.addresses.getOrDefault(player.getId(), List.of()).forEach(addresses::add);
		json.add("addresses", addresses);
		JsonArray sharedAddresses = new JsonArray();
		circle(player.getId()).skip(1).flatMap(o -> data.addresses.getOrDefault(o, List.of()).stream()).distinct()
			.filter(a -> !data.addresses.getOrDefault(player.getId(), List.of()).contains(a)).forEach(sharedAddresses::add);
		json.add("sharedAddresses", sharedAddresses);
		json.add("sharing", sharing(player));
		json.add("stocks", stocks);
		JsonArray trains = new JsonArray();
		circle(player.getId()).forEach(owner -> addTrains(trains, owner, player.getId()));
		json.add("trains", trains);
		return json;
	}

	/** Null if this player has no such stock list. */
	public JsonObject stock(UUID viewer, UUID id) {
		Optional<StockView> found = usableStock(viewer, id);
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
		if (lockedFor(found.get().owner(), network)) {
			json.addProperty("status", "locked");
			return json;
		}
		json.addProperty("status", "ok");
		json.addProperty("links", network.totalLinks.size());
		json.addProperty("unloadedLinks", Create.LOGISTICS.getUnloadedLinkCount(networkId));
		// Not getStacksByCount: that caches a sorted list inside a summary Create still shares with others.
		// And not the cached summary, which reads too low for up to a second after an order.
		InventorySummary summary = LogisticsManager.getSummaryOfNetwork(networkId, true);
		List<BigItemStack> stacks = new ArrayList<>(summary.getStacks());
		List<Alert> alerts = data.alerts.stream().filter(a -> a.stock().equals(id)).toList();
		// Things with an alert stay on the list when they run out. That is when they matter most.
		for (Alert alert : alerts)
			if (summary.getCountOf(alert.item()) == 0)
				stacks.add(new BigItemStack(alert.item(), 0));
		for (BigItemStack stack : stacks) {
			JsonObject item = new JsonObject();
			item.addProperty("key", itemKey(stack.stack));
			String icon = iconId(stack.stack);
			if (icons.want(viewer, icon, stack.stack.copyWithCount(1)))
				item.addProperty("icon", icon);
			item.addProperty("name", stack.stack.getHoverName().getString());
			item.addProperty("count", stack.count);
			item.addProperty("endless", stack.isInfinite());
			item.addProperty("stack", stack.stack.getMaxStackSize());
			item.addProperty("most", Math.min(stack.count, perPackage(stack.stack) * MAX_ORDER_PACKAGES));
			alerts.stream().filter(a -> ItemStack.isSameItemSameComponents(a.item(), stack.stack)).findFirst()
				.ifPresent(a -> item.addProperty("min", a.min()));
			items.add(item);
		}
		return json;
	}

	private void addLow(JsonArray low, UUID owner) {
		stocks(owner).forEach(s -> {
			List<Alert> alerts = data.alerts.stream().filter(a -> a.stock().equals(s.id())).toList();
			LogisticsNetwork network = Create.LOGISTICS.logisticsNetworks.get(s.network());
			if (alerts.isEmpty() || network == null || lockedFor(owner, network))
				return;
			int unloaded = Create.LOGISTICS.getUnloadedLinkCount(s.network());
			// Nothing to count is not the same as nothing left.
			if (unloaded >= network.totalLinks.size())
				return;
			InventorySummary summary = LogisticsManager.getSummaryOfNetwork(s.network(), true);
			for (Alert alert : alerts) {
				int count = summary.getCountOf(alert.item());
				if (count >= alert.min())
					continue;
				JsonObject json = new JsonObject();
				json.addProperty("stock", s.id().toString());
				json.addProperty("key", itemKey(alert.item()));
				json.addProperty("name", alert.item().getHoverName().getString());
				json.addProperty("count", count);
				json.addProperty("min", alert.min());
				json.addProperty("partial", unloaded > 0);
				low.add(json);
			}
		});
	}

	/** A minimum of 0 takes the alert away. */
	public AlertResult setAlert(UUID owner, UUID id, String key, int min) {
		if (min < 0 || min > MAX_ALERT_AMOUNT)
			return AlertResult.BAD_AMOUNT;
		Optional<StockView> found = findStock(owner, id);
		if (found.isEmpty() || lockedFor(owner, Create.LOGISTICS.logisticsNetworks.get(found.get().network())))
			return AlertResult.GONE;
		Optional<Alert> old = data.alerts.stream()
			.filter(a -> a.stock().equals(id) && itemKey(a.item()).equals(key)).findFirst();
		Optional<ItemStack> item = old.map(Alert::item)
			.or(() -> LogisticsManager.getSummaryOfNetwork(found.get().network(), true).getStacks().stream()
				.map(s -> s.stack).filter(s -> itemKey(s).equals(key)).findFirst());
		if (item.isEmpty())
			return AlertResult.GONE;
		if (min > 0 && old.isEmpty() && data.alerts.stream().filter(a -> a.stock().equals(id)).count() >= MAX_ALERTS)
			return AlertResult.TOO_MANY;
		old.ifPresent(data.alerts::remove);
		if (min > 0)
			// If it is low already, whoever is setting this can see that.
			data.alerts.add(new Alert(id, item.get().copyWithCount(1), min,
				LogisticsManager.getSummaryOfNetwork(found.get().network(), true).getCountOf(item.get()) < min));
		data.setDirty();
		return AlertResult.OK;
	}

	private void addTrains(JsonArray trains, UUID owner, UUID viewer) {
		for (Train train : Create.RAILWAYS.trains.values()) {
			if (!owner.equals(train.owner))
				continue;
			JsonObject json = new JsonObject();
			json.addProperty("id", train.id.toString());
			json.addProperty("name", train.name.getString());
			addFrom(json, viewer, owner);
			json.addProperty("speed", Math.abs(train.speed) * 20);
			json.addProperty("derailed", train.derailed);
			GlobalStation at = train.getCurrentStation();
			if (at != null)
				json.addProperty("at", at.name);
			GlobalStation to = train.navigation.destination;
			if (to != null) {
				json.addProperty("to", to.name);
				json.addProperty("distance", Math.round(train.navigation.distanceToDestination));
				json.addProperty("signal", train.navigation.waitingForSignal != null);
			}
			json.addProperty("schedule", train.runtime.getSchedule() == null ? "none"
				: train.runtime.completed ? "done" : train.runtime.paused ? "paused"
				: pausing.contains(train.id) ? "pausing" : "running");
			trains.add(json);
		}
	}

	/** Same id for things that look the same, also after a restart. Wear only shows as a bar, which isn't in the picture. */
	public String iconId(ItemStack stack) {
		ItemStack plain = stack.copyWithCount(1);
		if (plain.isDamageableItem())
			plain.setDamageValue(0);
		String id = BuiltInRegistries.ITEM.getKey(plain.getItem()).toString();
		if (!plain.getComponentsPatch().isEmpty())
			id += plain.save(server.registryAccess());
		return Pairing.hash(id).substring(0, 32);
	}

	/** Trains that will be paused once they arrive. */
	private final Set<UUID> pausing = new HashSet<>();

	/**
	 * Pausing a train on the move makes Create treat it as hand-driven, which changes how it plans its route.
	 * So a train finishes its trip first, and waits at that station. False if this player has no such train to pause.
	 */
	public boolean setTrainPaused(UUID owner, UUID id, boolean paused) {
		Train train = Create.RAILWAYS.trains.get(id);
		if (train == null || circle(owner).noneMatch(o -> o.equals(train.owner)) || train.runtime.getSchedule() == null || train.runtime.completed)
			return false;
		pausing.remove(id);
		if (paused)
			pausing.add(id);
		else
			train.runtime.paused = false;
		pauseArrivedTrains();
		return true;
	}

	/** Has to run every tick: a train may leave again right after it arrives. */
	void pauseArrivedTrains() {
		pausing.removeIf(id -> {
			Train train = Create.RAILWAYS.trains.get(id);
			if (train == null || train.runtime.getSchedule() == null)
				return true;
			// Having no destination isn't enough: Create also drops it for a moment to pick a new route mid-track.
			boolean arrived = train.navigation.destination == null && train.getCurrentStation() != null;
			train.runtime.paused |= arrived;
			return train.runtime.paused;
		});
	}

	// Ordering

	/** Names a stack, enchantments and all, for as long as the server runs. */
	static String itemKey(ItemStack stack) {
		return BuiltInRegistries.ITEM.getKey(stack.getItem()) + "#" + Integer.toHexString(ItemStack.hashItemAndComponents(stack));
	}

	/** Things that can't go in a shulker box are packed one stack at a time, and those stacks may be partly used up. */
	private static int perPackage(ItemStack stack) {
		return stack.getItem().canFitInsideContainerItems() ? stack.getMaxStackSize() * PackageItem.SLOTS : 1;
	}

	/** All or nothing: Create itself would quietly send whatever it can find. */
	public OrderResult order(UUID owner, UUID id, List<OrderLine> lines, String rawAddress) {
		String address = rawAddress.strip();
		if (!isAddress(address) || !areValid(lines))
			return OrderResult.BAD_ORDER;
		Optional<StockView> found = usableStock(owner, id);
		if (found.isEmpty())
			return OrderResult.GONE;
		if (lockedFor(found.get().owner(), Create.LOGISTICS.logisticsNetworks.get(found.get().network())))
			return OrderResult.LOCKED;
		List<OrderItem> items = identify(found.get().network(), lines);
		return items == null ? OrderResult.NOT_ENOUGH : send(found.get().network(), items, address);
	}

	private static boolean areValid(List<OrderLine> lines) {
		return !lines.isEmpty() && lines.size() <= MAX_ORDER_LINES && lines.stream().allMatch(l -> l.count() > 0)
			&& lines.stream().map(OrderLine::key).distinct().count() == lines.size();
	}

	/** Null if any of the keys isn't in stock, or could mean two things. */
	private static List<OrderItem> identify(UUID network, List<OrderLine> lines) {
		List<BigItemStack> available = LogisticsManager.getSummaryOfNetwork(network, true).getStacks();
		List<OrderItem> items = new ArrayList<>();
		for (OrderLine line : lines) {
			List<BigItemStack> matches = available.stream().filter(s -> itemKey(s.stack).equals(line.key())).toList();
			if (matches.size() != 1)
				return null;
			items.add(new OrderItem(matches.get(0).stack.copyWithCount(1), line.count()));
		}
		return items;
	}

	private static boolean isTooBig(List<OrderItem> items) {
		return items.stream().mapToLong(i -> (i.count() + (long) perPackage(i.item()) - 1) / perPackage(i.item())).sum()
			> MAX_ORDER_PACKAGES;
	}

	// Recipes

	/** Read again after the recipes or tags change. */
	public void forgetRecipes() {
		recipes = null;
	}

	private Recipes recipes() {
		if (recipes == null)
			recipes = new Recipes(server.getRecipeManager().getRecipes(), server.registryAccess());
		return recipes;
	}

	/** What's in a stock list this player may order from. Empty if it's gone or locked. */
	private Optional<List<BigItemStack>> orderable(UUID viewer, UUID id) {
		return usableStock(viewer, id)
			.filter(s -> {
				LogisticsNetwork network = Create.LOGISTICS.logisticsNetworks.get(s.network());
				return network != null && !lockedFor(s.owner(), network);
			}).map(s -> LogisticsManager.getSummaryOfNetwork(s.network(), true).getStacks());
	}

	/** The most times this can be made in one order. */
	private static int mostTimes(Recipes.Entry entry, List<List<BigItemStack>> options) {
		int can = 0;
		int cannot = MAX_ORDER_PACKAGES * PackageItem.SLOTS * 64 + 1;
		while (cannot - can > 1) {
			int times = (can + cannot) / 2;
			Recipes.Plan plan = Recipes.plan(entry, options, times);
			if (plan != null && fits(plan))
				can = times;
			else
				cannot = times;
		}
		return can;
	}

	private static boolean fits(Recipes.Plan plan) {
		return plan.items().size() <= MAX_ORDER_LINES && !isTooBig(plan.items());
	}

	/** Things to make with this in their name. Null if the stock list is gone or locked. */
	public JsonObject findRecipes(UUID viewer, UUID id, String query) {
		Optional<List<BigItemStack>> stock = orderable(viewer, id);
		if (stock.isEmpty())
			return null;
		JsonArray found = new JsonArray();
		if (!query.isBlank())
			for (List<Recipes.Entry> ways : recipes().search(query.strip(), MAX_FOUND_RECIPES)) {
				JsonObject json = new JsonObject();
				json.addProperty("key", ways.get(0).key());
				addItem(json, viewer, ways.get(0).result());
				json.addProperty("can", ways.stream().limit(MAX_WAYS)
					.anyMatch(w -> {
						Recipes.Plan plan = Recipes.plan(w, Recipes.options(w, stock.get()), 1);
						return plan != null && fits(plan);
					}));
				found.add(json);
			}
		JsonObject json = new JsonObject();
		json.add("found", found);
		return json;
	}

	/** Every way to make one thing, and what it takes. Null if the stock list is gone or locked. */
	public JsonObject recipe(UUID viewer, UUID id, String key) {
		Optional<List<BigItemStack>> stock = orderable(viewer, id);
		if (stock.isEmpty())
			return null;
		JsonArray ways = new JsonArray();
		for (Recipes.Entry way : recipes().making(key).stream().limit(MAX_WAYS).toList()) {
			List<List<BigItemStack>> options = Recipes.options(way, stock.get());
			JsonObject json = new JsonObject();
			json.addProperty("id", way.id().toString());
			json.addProperty("kind", way.kind());
			json.addProperty("makes", way.result().getCount());
			json.addProperty("grid", way.slots() != null);
			json.addProperty("most", mostTimes(way, options));
			JsonArray extras = new JsonArray();
			way.extras().forEach(extras::add);
			json.add("extras", extras);
			JsonArray needs = new JsonArray();
			for (int i = 0; i < options.size(); i++) {
				List<BigItemStack> option = options.get(i);
				JsonObject need = new JsonObject();
				ItemStack[] any = way.needs().get(i).ingredient().getItems();
				addItem(need, viewer, option.isEmpty() ? any[0] : option.get(0).stack);
				need.addProperty("per", way.needs().get(i).per());
				need.addProperty("have", option.stream().mapToLong(o -> o.count).sum());
				need.addProperty("choice", any.length > 1);
				needs.add(need);
			}
			json.add("needs", needs);
			ways.add(json);
		}
		JsonObject json = new JsonObject();
		json.add("ways", ways);
		return json;
	}

	private void addItem(JsonObject json, UUID viewer, ItemStack item) {
		json.addProperty("name", item.getHoverName().getString());
		String icon = iconId(item);
		if (icons.want(viewer, icon, item.copyWithCount(1)))
			json.addProperty("icon", icon);
	}

	/** Orders what it takes to make this so many times. */
	public OrderResult orderRecipe(UUID player, UUID id, ResourceLocation recipe, int times, String rawAddress) {
		String address = rawAddress.strip();
		if (!isAddress(address) || times < 1)
			return OrderResult.BAD_ORDER;
		Optional<StockView> found = usableStock(player, id);
		Optional<Recipes.Entry> entry = recipes().get(recipe);
		if (found.isEmpty() || entry.isEmpty())
			return OrderResult.GONE;
		UUID network = found.get().network();
		if (lockedFor(found.get().owner(), Create.LOGISTICS.logisticsNetworks.get(network)))
			return OrderResult.LOCKED;
		Recipes.Plan plan = Recipes.plan(entry.get(),
			Recipes.options(entry.get(), LogisticsManager.getSummaryOfNetwork(network, true).getStacks()), times);
		if (plan == null)
			return OrderResult.NOT_ENOUGH;
		return fits(plan) ? send(network, plan.items(), plan.crafts(), address) : OrderResult.TOO_BIG;
	}

	private static OrderResult send(UUID network, List<OrderItem> items, String address) {
		return send(network, items, List.of(), address);
	}

	private static OrderResult send(UUID network, List<OrderItem> items, List<CraftingEntry> crafts, String address) {
		InventorySummary available = LogisticsManager.getSummaryOfNetwork(network, true);
		if (items.stream().anyMatch(i -> i.count() > available.getCountOf(i.item())))
			return OrderResult.NOT_ENOUGH;
		if (isTooBig(items))
			return OrderResult.TOO_BIG;

		// The same steps as LogisticsManager.broadcastPackageRequest, stopping if the packagers can't cover it.
		List<BigItemStack> wanted = items.stream().map(i -> new BigItemStack(i.item().copy(), i.count())).toList();
		var requests = LogisticsManager.findPackagersForRequest(network,
			new PackageOrderWithCrafts(new PackageOrder(wanted), crafts), null, address);
		if (requests.values().stream().mapToInt(PackagingRequest::getCount).sum() < items.stream().mapToInt(OrderItem::count).sum())
			return OrderResult.NOT_ENOUGH;
		if (requests.keySet().stream().anyMatch(p -> p.isTooBusyFor(RequestType.PLAYER)))
			return OrderResult.BUSY;
		LogisticsManager.performPackageRequests(requests);
		return OrderResult.SENT;
	}

	public SaveResult saveOrder(UUID owner, UUID id, String rawName, List<OrderLine> lines, String rawAddress) {
		String name = rawName.strip();
		String address = rawAddress.strip();
		if (name.isEmpty() || name.length() > MAX_NAME_LENGTH)
			return SaveResult.BAD_NAME;
		if (!isAddress(address) || !areValid(lines))
			return SaveResult.BAD_ORDER;
		Optional<StockView> found = findStock(owner, id);
		if (found.isEmpty() || lockedFor(owner, Create.LOGISTICS.logisticsNetworks.get(found.get().network())))
			return SaveResult.GONE;
		if (isSavedNameTaken(id, name, null))
			return SaveResult.NAME_TAKEN;
		if (data.savedOrders.stream().filter(o -> o.stock().equals(id)).count() >= MAX_SAVED_ORDERS)
			return SaveResult.TOO_MANY;
		List<OrderItem> items = identify(found.get().network(), lines);
		if (items == null)
			return SaveResult.GONE;
		if (isTooBig(items))
			return SaveResult.BAD_ORDER;
		data.savedOrders.add(new SavedOrder(UUID.randomUUID(), id, name, address, items));
		data.setDirty();
		return SaveResult.OK;
	}

	public OrderResult sendSaved(UUID owner, UUID id) {
		Optional<SavedOrder> order = circle(owner).flatMap(o -> findSaved(o, id).stream()).findFirst();
		if (order.isEmpty())
			return OrderResult.GONE;
		StockView stock = usableStock(owner, order.get().stock()).orElseThrow();
		UUID network = stock.network();
		if (lockedFor(stock.owner(), Create.LOGISTICS.logisticsNetworks.get(network)))
			return OrderResult.LOCKED;
		return send(network, order.get().items(), order.get().address());
	}

	/** Same rule as Create's own mayInteract, which needs the player to be online. */
	static boolean lockedFor(UUID player, LogisticsNetwork network) {
		return network != null && network.locked && network.owner != null && !network.owner.equals(player);
	}
}
