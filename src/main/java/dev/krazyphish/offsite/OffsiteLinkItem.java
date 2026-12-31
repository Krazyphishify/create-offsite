package dev.krazyphish.offsite;

import java.util.List;

import dev.krazyphish.offsite.OffsiteService.Added;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

public class OffsiteLinkItem extends Item {
	public OffsiteLinkItem(Properties properties) {
		super(properties);
	}

	/** Runs before Create, which would otherwise put this item in the link's frequency slot. */
	static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
		Player player = event.getEntity();
		if (!event.getItemStack().is(Offsite.LINK_ITEM) || player.isShiftKeyDown() || player.isSpectator()
			|| !OffsiteService.canAdd(event.getLevel(), event.getPos()))
			return;
		event.setCanceled(true);
		event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide));
		if (!(player instanceof ServerPlayer serverPlayer) || !allowed(serverPlayer))
			return;
		Added added = Offsite.service().add(player.getUUID(), serverPlayer.serverLevel(), event.getPos());
		boolean good = !added.name().isEmpty();
		player.displayClientMessage(Component.translatable("offsite.add." + added.result().name().toLowerCase(java.util.Locale.ROOT),
			added.name()).withStyle(good ? ChatFormatting.GOLD : ChatFormatting.RED), true);
	}

	@Override
	public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
		if (player instanceof ServerPlayer serverPlayer && allowed(serverPlayer))
			OffsiteNetwork.sendSettings(serverPlayer, !player.isShiftKeyDown(), "");
		return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
	}

	private static boolean allowed(ServerPlayer player) {
		if (Offsite.service() == null)
			return false;
		if (Offsite.service().mayUse(player.getGameProfile()))
			return true;
		player.displayClientMessage(Component.translatable("offsite.operators_only").withStyle(ChatFormatting.RED), true);
		return false;
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
		for (String line : List.of("block", "air", "sneak"))
			tooltip.add(Component.translatable("item.offsite.offsite_link." + line).withStyle(ChatFormatting.GRAY));
	}
}
