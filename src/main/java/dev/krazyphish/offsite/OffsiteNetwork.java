package dev.krazyphish.offsite;

import java.util.List;
import java.util.UUID;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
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

	/** Where the page is. The address is empty if the server's owner didn't set one. Port 0 means the page is down. */
	public record Reach(String address, int port) {
		static final StreamCodec<ByteBuf, Reach> CODEC = StreamCodec.composite(
			ByteBufCodecs.STRING_UTF8, Reach::address, ByteBufCodecs.VAR_INT, Reach::port, Reach::new);
	}

	/** Code is empty unless one was just made. Notice is a translation key, or empty. */
	public record Settings(String code, String notice, Reach reach, int phones, List<Entry> entries) implements CustomPacketPayload {
		public static final Type<Settings> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Offsite.ID, "settings"));
		static final StreamCodec<ByteBuf, Settings> CODEC = StreamCodec.composite(
			ByteBufCodecs.STRING_UTF8, Settings::code, ByteBufCodecs.STRING_UTF8, Settings::notice,
			Reach.CODEC, Settings::reach, ByteBufCodecs.VAR_INT, Settings::phones,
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

	public record WantedIcon(String id, ItemStack stack) {
		static final StreamCodec<RegistryFriendlyByteBuf, WantedIcon> CODEC = StreamCodec.composite(
			ByteBufCodecs.STRING_UTF8, WantedIcon::id, ItemStack.STREAM_CODEC, WantedIcon::stack, WantedIcon::new);
	}

	/** Asks a player's game to draw some items. */
	public record IconRequest(List<WantedIcon> icons) implements CustomPacketPayload {
		public static final Type<IconRequest> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Offsite.ID, "icon_request"));
		static final StreamCodec<RegistryFriendlyByteBuf, IconRequest> CODEC =
			WantedIcon.CODEC.apply(ByteBufCodecs.list()).map(IconRequest::new, IconRequest::icons);

		@Override
		public Type<IconRequest> type() {
			return TYPE;
		}
	}

	public record IconUpload(String id, byte[] png) implements CustomPacketPayload {
		public static final Type<IconUpload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Offsite.ID, "icon_upload"));
		static final StreamCodec<ByteBuf, IconUpload> CODEC = StreamCodec.composite(
			ByteBufCodecs.stringUtf8(64), IconUpload::id, ByteBufCodecs.byteArray(Icons.MAX_BYTES), IconUpload::png,
			IconUpload::new);

		@Override
		public Type<IconUpload> type() {
			return TYPE;
		}
	}

	static void register(RegisterPayloadHandlersEvent event) {
		var registrar = event.registrar("3");
		registrar.playToClient(IconRequest.TYPE, IconRequest.CODEC,
			(request, context) -> dev.krazyphish.offsite.client.IconPainter.request(request));
		registrar.playToServer(IconUpload.TYPE, IconUpload.CODEC, (upload, context) -> {
			if (Offsite.service() != null)
				Offsite.service().icons.accept(context.player().getUUID(), upload.id(), upload.png());
		});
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
		PacketDistributor.sendToPlayer(player, new Settings(code, notice,
			new Reach(OffsiteConfig.PUBLIC_ADDRESS.get().strip(), web == null ? 0 : web.port()),
			service.phoneCount(player.getUUID()), service.entries(player.getUUID())));
	}
}
