package dev.krazyphish.offsite;

import java.util.UUID;

import com.simibubi.create.content.redstone.link.IRedstoneLinkable;
import com.simibubi.create.content.redstone.link.RedstoneLinkNetworkHandler.Frequency;

import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

/**
 * An invisible Redstone Link transmitter, sitting where the link it was copied from stands.
 * As a sensor it stays silent, and only marks which link to read.
 * It reaches as far as a real link there would, and moves along when that link does.
 */
public class PhoneSwitch implements IRedstoneLinkable {
	public final UUID id;
	public final UUID owner;
	private String name;
	private GlobalPos pos;
	/** The mark on the link we follow. Null for switches saved before links were marked. */
	private UUID link;
	private Couple<Frequency> key;
	private boolean on;
	private boolean sensor;
	private boolean removed;

	public PhoneSwitch(UUID id, UUID owner, String name, GlobalPos pos, UUID link, Couple<Frequency> key, boolean on, boolean sensor) {
		this.id = id;
		this.owner = owner;
		this.name = name;
		this.pos = pos;
		this.link = link;
		this.key = key;
		this.on = on;
		this.sensor = sensor;
	}

	public String name() {
		return name;
	}

	void rename(String name) {
		this.name = name;
	}

	public GlobalPos pos() {
		return pos;
	}

	UUID link() {
		return link;
	}

	void setLink(UUID link) {
		this.link = link;
	}

	/** Only while detached from Create's link network, which files links by level and frequency. */
	void retarget(GlobalPos pos, Couple<Frequency> key) {
		this.pos = pos;
		this.key = key;
	}

	public boolean isOn() {
		return on;
	}

	public boolean isSensor() {
		return sensor;
	}

	/** Always comes out switched off, so nothing starts moving because of it. */
	void setSensor(boolean sensor) {
		this.sensor = sensor;
		on = false;
	}

	void setOn(boolean on) {
		this.on = on;
	}

	void markRemoved() {
		removed = true;
	}

	@Override
	public int getTransmittedStrength() {
		return on ? 15 : 0;
	}

	@Override
	public void setReceivedStrength(int power) {}

	@Override
	public boolean isListening() {
		return false;
	}

	@Override
	public boolean isAlive() {
		return !removed;
	}

	@Override
	public Couple<Frequency> getNetworkKey() {
		return key;
	}

	@Override
	public BlockPos getLocation() {
		return pos.pos();
	}

	CompoundTag save(HolderLookup.Provider registries) {
		CompoundTag tag = new CompoundTag();
		tag.putUUID("Id", id);
		tag.putUUID("Owner", owner);
		tag.putString("Name", name);
		tag.put("Pos", OffsiteData.savePos(pos));
		if (link != null)
			tag.putUUID("Link", link);
		tag.put("First", key.getFirst().getStack().saveOptional(registries));
		tag.put("Second", key.getSecond().getStack().saveOptional(registries));
		tag.putBoolean("On", on);
		tag.putBoolean("Sensor", sensor);
		return tag;
	}

	/** Null if a frequency item no longer exists: guessing would put the switch on some other channel. */
	static PhoneSwitch load(CompoundTag tag, HolderLookup.Provider registries) {
		CompoundTag first = tag.getCompound("First");
		CompoundTag second = tag.getCompound("Second");
		ItemStack firstStack = ItemStack.parseOptional(registries, first);
		ItemStack secondStack = ItemStack.parseOptional(registries, second);
		if (firstStack.isEmpty() != first.isEmpty() || secondStack.isEmpty() != second.isEmpty())
			return null;
		return new PhoneSwitch(tag.getUUID("Id"), tag.getUUID("Owner"), tag.getString("Name"),
			OffsiteData.loadPos(tag.getCompound("Pos")), tag.hasUUID("Link") ? tag.getUUID("Link") : null,
			Couple.create(Frequency.of(firstStack), Frequency.of(secondStack)), tag.getBoolean("On"), tag.getBoolean("Sensor"));
	}
}
