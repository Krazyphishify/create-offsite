package dev.krazyphish.offsite;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;

@Mod(Offsite.ID)
public class Offsite {
	public static final String ID = "offsite";
	private static final int HALF_SECOND = 10;
	public static final Logger LOGGER = LogUtils.getLogger();

	public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
	public static final DeferredItem<OffsiteLinkItem> LINK_ITEM = ITEMS.registerItem("offsite_link", OffsiteLinkItem::new,
		new Item.Properties().stacksTo(1));

	private static OffsiteService service;
	private static WebServer web;

	public Offsite(IEventBus modBus, ModContainer container) {
		container.registerConfig(ModConfig.Type.COMMON, OffsiteConfig.SPEC);
		ITEMS.register(modBus);
		modBus.addListener(OffsiteNetwork::register);
		modBus.addListener(Offsite::fillCreativeTab);
		NeoForge.EVENT_BUS.register(this);
		NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, OffsiteLinkItem::onRightClickBlock);
	}

	private static void fillCreativeTab(BuildCreativeModeTabContentsEvent event) {
		if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES)
			event.accept(LINK_ITEM);
	}

	/** Null while no world is running. */
	public static OffsiteService service() {
		return service;
	}

	/** Null when the web server is off or could not start. */
	public static WebServer web() {
		return web;
	}

	@SubscribeEvent
	public void onStarted(ServerStartedEvent event) {
		service = new OffsiteService(event.getServer());
		event.getServer().getAllLevels().forEach(service::attachSwitches);
		web = WebServer.start(service, OffsiteConfig.PORT.get(), OffsiteConfig.LOCAL_NETWORK_ONLY.get());
	}

	@SubscribeEvent
	public void onTick(ServerTickEvent.Post event) {
		if (service == null)
			return;
		service.pauseArrivedTrains();
		if (event.getServer().getTickCount() % HALF_SECOND == 0)
			service.everyHalfSecond();
	}

	@SubscribeEvent
	public void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
		if (service != null)
			service.icons.joined(event.getEntity().getUUID());
	}

	/** Some mods open dimensions after startup. Create prepares its link network in the same event, so go after it. */
	@SubscribeEvent(priority = EventPriority.LOWEST)
	public void onLevelLoad(LevelEvent.Load event) {
		if (service != null && event.getLevel() instanceof ServerLevel level)
			service.attachSwitches(level);
	}

	@SubscribeEvent
	public void onReload(TagsUpdatedEvent event) {
		if (service != null && event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD)
			service.forgetRecipes();
	}

	@SubscribeEvent
	public void onStopping(ServerStoppingEvent event) {
		if (web != null)
			web.stop();
		web = null;
		service = null;
	}
}
