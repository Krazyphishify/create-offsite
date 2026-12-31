package dev.krazyphish.offsite;

import java.util.List;
import java.util.UUID;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.codec.NeoForgeStreamCodecs;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** The settings screen. The server sends everything it shows; the screen sends back what was clicked. */
public class OffsiteNetwork {
	public record Entry(UUID id, String name, boolean stock) {
		static final StreamCodec<ByteBuf, Entry> CODEC = StreamCodec.composite(
			UUIDUtil.STREAM_CODEC, Entry::id, ByteBufCodecs.STRING_UTF8, Entry::name, ByteBufCodecs.BOOL, Entry::stock,
			Entry::new);
	}

	/** Code is empty unless one was just made. Notice is a translation key, or empty. Port 0 means the page is down. */
	public record Settings(String code, String notice, int port, int phones, List<Entry> entries) implements CustomPacketPayload {
		public static final Type<Settings> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Offsite.ID, "settings"));
		static final StreamCodec<ByteBuf, Settings> CODEC = StreamCodec.composite(
			ByteBufCodecs.STRING_UTF8, Settings::code, ByteBufCodecs.STRING_UTF8, Settings::notice,
			ByteBufCodecs.VAR_INT, Settings::port, ByteBufCodecs.VAR_INT, Settings::phones,
			Entry.CODEC.apply(ByteBufCodecs.list()), Settings::entries, Settings::new);

		@Override
		public Type<Settings> type() {
			return TYPE;
		}
	}

	public enum Kind {
		NEW_CODE, RENAME, REMOVE, UNLINK_PHONES
	}

	/** Id and name only matter to the kinds that need them. */
	public record Action(Kind kind, UUID id, String name) implements CustomPacketPayload {
		public static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Offsite.ID, "action"));
		static final StreamCodec<FriendlyByteBuf, Action> CODEC = StreamCodec.composite(
			NeoForgeStreamCodecs.enumCodec(Kind.class), Action::kind, UUIDUtil.STREAM_CODEC, Action::id,
			ByteBufCodecs.stringUtf8(256), Action::name, Action::new);

		@Override
		public Type<Action> type() {
			return TYPE;
		}
	}

	static void register(RegisterPayloadHandlersEvent event) {
		var registrar = event.registrar("1");
		registrar.playToClient(Settings.TYPE, Settings.CODEC,
			(settings, context) -> dev.krazyphish.offsite.client.SettingsScreen.show(settings));
		registrar.playToServer(Action.TYPE, Action.CODEC,
			(action, context) -> handle((ServerPlayer) context.player(), action));
	}

	public static void handle(ServerPlayer player, Action action) {
		OffsiteService service = Offsite.service();
		if (service == null || !player.isHolding(Offsite.LINK_ITEM.get()) || !service.mayUse(player.getGameProfile()))
			return;
		UUID owner = player.getUUID();
		String notice = switch (action.kind()) {
			case NEW_CODE -> {
				sendSettings(player, true, "");
				yield null;
			}
			case RENAME -> switch (service.rename(owner, action.id(), action.name())) {
				case OK, GONE -> "";
				case BAD_NAME -> "offsite.screen.bad_name";
				case NAME_TAKEN -> "offsite.screen.name_taken";
			};
			case REMOVE -> {
				service.remove(owner, action.id());
				yield "";
			}
			case UNLINK_PHONES -> {
				service.unlinkAllPhones(owner);
				yield "";
			}
		};
		if (notice != null)
			sendSettings(player, false, notice);
	}

	static void sendSettings(ServerPlayer player, boolean withCode, String notice) {
		OffsiteService service = Offsite.service();
		WebServer web = Offsite.web();
		String code = withCode && web != null ? service.pairing.issue(player.getGameProfile()) : "";
		PacketDistributor.sendToPlayer(player, new Settings(code, notice, web == null ? 0 : web.port(),
			service.phoneCount(player.getUUID()), service.entries(player.getUUID())));
	}
}
