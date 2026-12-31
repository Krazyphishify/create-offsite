package dev.krazyphish.offsite;

import java.util.List;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/** Messages are plain text, not translation keys, so clients do not need the mod. */
public class OffsiteCommands {
	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("offsite")
			.requires(source -> !OffsiteConfig.OPERATORS_ONLY.get() || source.hasPermission(2))
			.then(Commands.literal("link").executes(OffsiteCommands::link))
			.then(Commands.literal("unlink").executes(OffsiteCommands::unlink))
			.then(Commands.literal("list").executes(OffsiteCommands::list))
			.then(Commands.literal("add")
				.then(Commands.argument("name", StringArgumentType.greedyString()).executes(OffsiteCommands::add)))
			.then(Commands.literal("remove")
				.then(Commands.argument("name", StringArgumentType.greedyString())
					.suggests((context, builder) -> SharedSuggestionProvider.suggest(
						Offsite.service().names(context.getSource().getPlayerOrException().getUUID()), builder))
					.executes(OffsiteCommands::remove))));
	}

	private static int link(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		ServerPlayer player = context.getSource().getPlayerOrException();
		if (Offsite.web() == null)
			return fail(context, "The phone page isn't running. The server log says why; the port may already be in use.");
		String code = Offsite.service().pairing.issue(player.getGameProfile());
		return reply(context, Component.literal("Phone code: ")
			.append(Component.literal(code.substring(0, 4) + "-" + code.substring(4))
				.withStyle(style -> style.withColor(ChatFormatting.GOLD).withBold(true)
					.withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, code))))
			.append("\nOpen your server's address on port " + Offsite.web().port()
				+ " in your phone's browser and type it in. It works once, for 5 minutes."));
	}

	private static int unlink(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		int count = Offsite.service().unlinkAllPhones(context.getSource().getPlayerOrException().getUUID());
		return reply(context, Component.literal("Unlinked " + count + (count == 1 ? " phone." : " phones.")));
	}

	private static int list(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		List<String> names = Offsite.service().names(context.getSource().getPlayerOrException().getUUID()).toList();
		return reply(context, Component.literal(names.isEmpty()
			? "Nothing on your phone yet. Look at a Redstone Link or Stock Link and use /offsite add <name>."
			: "On your phone: " + String.join(", ", names)));
	}

	private static int add(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		ServerPlayer player = context.getSource().getPlayerOrException();
		String name = StringArgumentType.getString(context, "name").strip();
		HitResult hit = player.pick(player.blockInteractionRange(), 1, false);
		if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK)
			return fail(context, "Look at a Redstone Link, Stock Link or Stock Ticker first.");
		return switch (Offsite.service().add(player.getUUID(), player.serverLevel(), block.getBlockPos(), name)) {
			case SWITCH -> reply(context, Component.literal("Added switch \"" + name + "\". It starts switched off."));
			case STOCK -> reply(context, Component.literal("Added stock list \"" + name + "\"."));
			case NOTHING_THERE -> fail(context, "That isn't a Redstone Link, Stock Link or Stock Ticker.");
			case NO_FREQUENCY -> fail(context, "Set that link's frequency first. Untuned links all share one channel.");
			case LOCKED -> fail(context, "Someone else has locked that stock network.");
			case NAME_TAKEN -> fail(context, "You already have something called \"" + name + "\".");
			case BAD_NAME -> fail(context, "Names can be up to " + OffsiteService.MAX_NAME_LENGTH + " characters.");
		};
	}

	private static int remove(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		String name = StringArgumentType.getString(context, "name").strip();
		if (!Offsite.service().remove(context.getSource().getPlayerOrException().getUUID(), name))
			return fail(context, "You have nothing called \"" + name + "\".");
		return reply(context, Component.literal("Removed \"" + name + "\"."));
	}

	private static int reply(CommandContext<CommandSourceStack> context, Component message) {
		context.getSource().sendSuccess(() -> message, false);
		return 1;
	}

	private static int fail(CommandContext<CommandSourceStack> context, String message) {
		context.getSource().sendFailure(Component.literal(message));
		return 0;
	}
}
