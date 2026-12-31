package dev.krazyphish.offsite;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

import net.minecraft.server.level.ServerLevel;

@Mod(Offsite.ID)
public class Offsite {
	public static final String ID = "offsite";
	public static final Logger LOGGER = LogUtils.getLogger();

	private static OffsiteService service;
	private static WebServer web;

	public Offsite(ModContainer container) {
		container.registerConfig(ModConfig.Type.COMMON, OffsiteConfig.SPEC);
		NeoForge.EVENT_BUS.register(this);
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
	public void onCommands(RegisterCommandsEvent event) {
		OffsiteCommands.register(event.getDispatcher());
	}

	@SubscribeEvent
	public void onStarted(ServerStartedEvent event) {
		service = new OffsiteService(event.getServer());
		event.getServer().getAllLevels().forEach(service::attachSwitches);
		web = WebServer.start(service, OffsiteConfig.PORT.get(), OffsiteConfig.LOCAL_NETWORK_ONLY.get());
	}

	/** Some mods open dimensions after startup. Create prepares its link network in the same event, so go after it. */
	@SubscribeEvent(priority = EventPriority.LOWEST)
	public void onLevelLoad(LevelEvent.Load event) {
		if (service != null && event.getLevel() instanceof ServerLevel level)
			service.attachSwitches(level);
	}

	@SubscribeEvent
	public void onStopping(ServerStoppingEvent event) {
		if (web != null)
			web.stop();
		web = null;
		service = null;
	}
}
