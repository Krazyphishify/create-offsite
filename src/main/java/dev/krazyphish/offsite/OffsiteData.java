package dev.krazyphish.offsite;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mojang.authlib.GameProfile;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

/** Everything that survives a restart. */
public class OffsiteData extends SavedData {
	/** A stock network, by Create's network id. */
	public record StockView(UUID id, UUID owner, String name, UUID network) {}

	/** Flags an item on that stock list once there are fewer than this many. Told is whether the owner has heard about it. */
	public record Alert(UUID stock, ItemStack item, int min, boolean told) {}

	/** Lets the friend use whatever the owner has on their phone. */
	public record Share(GameProfile owner, GameProfile friend) {}

	public final List<Share> shares = new ArrayList<>();

	public record OrderItem(ItemStack item, int count) {}

	/** An order to send again from the same stock list. */
	public record SavedOrder(UUID id, UUID stock, String name, String address, List<OrderItem> items) {}

	public final List<SavedOrder> savedOrders = new ArrayList<>();
	/** Where each player can send orders, in the order they were added. */
	public final Map<UUID, List<String>> addresses = new HashMap<>();
	public final List<Alert> alerts = new ArrayList<>();
	public final List<PhoneSwitch> switches = new ArrayList<>();
	public final List<StockView> stocks = new ArrayList<>();
	/** Token hash to the player whose phone it is. */
	public final Map<String, GameProfile> phones = new HashMap<>();
	/** Token hash to where that phone gets its notifications. */
	public final Map<String, WebPush.Target> pushTargets = new HashMap<>();
	private WebPush.Identity pushIdentity;
	/** Switches we could not read, kept as they were in case the missing mod comes back. */
	private final ListTag unreadable = new ListTag();

	public static OffsiteData get(MinecraftServer server) {
		return server.overworld().getDataStorage()
			.computeIfAbsent(new SavedData.Factory<>(OffsiteData::new, OffsiteData::load), Offsite.ID);
	}

	public WebPush.Identity pushIdentity() {
		if (pushIdentity == null) {
			pushIdentity = WebPush.newIdentity();
			setDirty();
		}
		return pushIdentity;
	}

	static OffsiteData load(CompoundTag tag, HolderLookup.Provider registries) {
		OffsiteData data = new OffsiteData();
		for (Tag t : tag.getList("Switches", Tag.TAG_COMPOUND)) {
			PhoneSwitch loaded = PhoneSwitch.load((CompoundTag) t, registries);
			if (loaded != null) {
				data.switches.add(loaded);
				continue;
			}
			data.unreadable.add(t);
			Offsite.LOGGER.warn("Skipping switch '{}': its frequency item no longer exists",
				((CompoundTag) t).getString("Name"));
		}
		for (Tag t : tag.getList("Stocks", Tag.TAG_COMPOUND)) {
			CompoundTag s = (CompoundTag) t;
			data.stocks.add(new StockView(s.getUUID("Id"), s.getUUID("Owner"), s.getString("Name"), s.getUUID("Network")));
		}
		for (Tag t : tag.getList("Alerts", Tag.TAG_COMPOUND)) {
			CompoundTag a = (CompoundTag) t;
			ItemStack item = ItemStack.parseOptional(registries, a.getCompound("Item"));
			// The item's mod is gone, so there is nothing left to run out of.
			if (!item.isEmpty())
				data.alerts.add(new Alert(a.getUUID("Stock"), item, a.getInt("Min"), a.getBoolean("Told")));
		}
		for (Tag t : tag.getList("Shares", Tag.TAG_COMPOUND)) {
			CompoundTag s = (CompoundTag) t;
			data.shares.add(new Share(new GameProfile(s.getUUID("Owner"), s.getString("OwnerName")),
				new GameProfile(s.getUUID("Friend"), s.getString("FriendName"))));
		}
		for (Tag t : tag.getList("SavedOrders", Tag.TAG_COMPOUND)) {
			CompoundTag o = (CompoundTag) t;
			List<OrderItem> items = new ArrayList<>();
			for (Tag i : o.getList("Items", Tag.TAG_COMPOUND))
				items.add(new OrderItem(ItemStack.parseOptional(registries, ((CompoundTag) i).getCompound("Item")),
					((CompoundTag) i).getInt("Count")));
			if (items.stream().anyMatch(i -> i.item().isEmpty())) {
				Offsite.LOGGER.warn("Dropping saved order '{}': one of its items no longer exists", o.getString("Name"));
				continue;
			}
			data.savedOrders.add(new SavedOrder(o.getUUID("Id"), o.getUUID("Stock"), o.getString("Name"), o.getString("Address"), items));
		}
		for (Tag t : tag.getList("Addresses", Tag.TAG_COMPOUND)) {
			CompoundTag a = (CompoundTag) t;
			List<String> list = new ArrayList<>();
			a.getList("List", Tag.TAG_STRING).forEach(s -> list.add(s.getAsString()));
			data.addresses.put(a.getUUID("Player"), list);
		}
		for (Tag t : tag.getList("Phones", Tag.TAG_COMPOUND)) {
			CompoundTag p = (CompoundTag) t;
			data.phones.put(p.getString("Hash"), new GameProfile(p.getUUID("Player"), p.getString("Name")));
			if (p.contains("Push")) {
				CompoundTag push = p.getCompound("Push");
				data.pushTargets.put(p.getString("Hash"),
					new WebPush.Target(push.getString("Endpoint"), push.getString("Key"), push.getString("Auth")));
			}
		}
		if (tag.contains("PushPrivate"))
			data.pushIdentity = new WebPush.Identity(tag.getByteArray("PushPrivate"), tag.getByteArray("PushPublic"));
		return data;
	}

	@Override
	public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
		ListTag switchList = unreadable.copy();
		switches.forEach(s -> switchList.add(s.save(registries)));
		tag.put("Switches", switchList);

		ListTag stockList = new ListTag();
		for (StockView s : stocks) {
			CompoundTag t = new CompoundTag();
			t.putUUID("Id", s.id());
			t.putUUID("Owner", s.owner());
			t.putString("Name", s.name());
			t.putUUID("Network", s.network());
			stockList.add(t);
		}
		tag.put("Stocks", stockList);

		ListTag alertList = new ListTag();
		for (Alert a : alerts) {
			CompoundTag t = new CompoundTag();
			t.putUUID("Stock", a.stock());
			t.put("Item", a.item().save(registries));
			t.putInt("Min", a.min());
			t.putBoolean("Told", a.told());
			alertList.add(t);
		}
		tag.put("Alerts", alertList);

		ListTag shareList = new ListTag();
		for (Share s : shares) {
			CompoundTag t = new CompoundTag();
			t.putUUID("Owner", s.owner().getId());
			t.putString("OwnerName", s.owner().getName());
			t.putUUID("Friend", s.friend().getId());
			t.putString("FriendName", s.friend().getName());
			shareList.add(t);
		}
		tag.put("Shares", shareList);

		ListTag orderList = new ListTag();
		for (SavedOrder o : savedOrders) {
			ListTag items = new ListTag();
			for (OrderItem i : o.items()) {
				CompoundTag item = new CompoundTag();
				item.put("Item", i.item().save(registries));
				item.putInt("Count", i.count());
				items.add(item);
			}
			CompoundTag t = new CompoundTag();
			t.putUUID("Id", o.id());
			t.putUUID("Stock", o.stock());
			t.putString("Name", o.name());
			t.putString("Address", o.address());
			t.put("Items", items);
			orderList.add(t);
		}
		tag.put("SavedOrders", orderList);

		ListTag addressList = new ListTag();
		addresses.forEach((player, list) -> {
			ListTag names = new ListTag();
			list.forEach(name -> names.add(StringTag.valueOf(name)));
			CompoundTag t = new CompoundTag();
			t.putUUID("Player", player);
			t.put("List", names);
			addressList.add(t);
		});
		tag.put("Addresses", addressList);

		ListTag phoneList = new ListTag();
		phones.forEach((hash, profile) -> {
			CompoundTag t = new CompoundTag();
			t.putString("Hash", hash);
			t.putUUID("Player", profile.getId());
			t.putString("Name", profile.getName());
			WebPush.Target target = pushTargets.get(hash);
			if (target != null) {
				CompoundTag push = new CompoundTag();
				push.putString("Endpoint", target.endpoint());
				push.putString("Key", target.key());
				push.putString("Auth", target.auth());
				t.put("Push", push);
			}
			phoneList.add(t);
		});
		tag.put("Phones", phoneList);
		if (pushIdentity != null) {
			tag.putByteArray("PushPrivate", pushIdentity.privateKey());
			tag.putByteArray("PushPublic", pushIdentity.publicKey());
		}
		return tag;
	}

	static CompoundTag savePos(GlobalPos pos) {
		CompoundTag tag = new CompoundTag();
		tag.putString("Dim", pos.dimension().location().toString());
		tag.putLong("Pos", pos.pos().asLong());
		return tag;
	}

	static GlobalPos loadPos(CompoundTag tag) {
		return GlobalPos.of(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(tag.getString("Dim"))),
			BlockPos.of(tag.getLong("Pos")));
	}
}
