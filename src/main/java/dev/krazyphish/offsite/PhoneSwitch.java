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
 * It reaches as far as a real link there would.
 */
public class PhoneSwitch implements IRedstoneLinkable {
	public final UUID id;
	public final UUID owner;
	private String name;
	public final GlobalPos pos;
	private Couple<Frequency> key;
	private boolean on;
	private boolean removed;

	public PhoneSwitch(UUID id, UUID owner, String name, GlobalPos pos, Couple<Frequency> key, boolean on) {
		this.id = id;
		this.owner = owner;
		this.name = name;
		this.pos = pos;
		this.key = key;
		this.on = on;
	}

	public String name() {
		return name;
	}

	void rename(String name) {
		this.name = name;
	}

	/** Only while detached from Create's link network, which files links by frequency. */
	void setKey(Couple<Frequency> key) {
		this.key = key;
	}

	public boolean isOn() {
		return on;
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
		tag.put("First", key.getFirst().getStack().saveOptional(registries));
		tag.put("Second", key.getSecond().getStack().saveOptional(registries));
		tag.putBoolean("On", on);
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
			OffsiteData.loadPos(tag.getCompound("Pos")),
			Couple.create(Frequency.of(firstStack), Frequency.of(secondStack)), tag.getBoolean("On"));
	}
}
