package dev.krazyphish.offsite;

import net.neoforged.neoforge.common.ModConfigSpec;

public class OffsiteConfig {
	private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

	public static final ModConfigSpec.IntValue PORT = BUILDER
		.comment("Port the phone page is served on. Needs a restart to change.")
		.defineInRange("port", 25590, 1, 65535);

	public static final ModConfigSpec.BooleanValue LOCAL_NETWORK_ONLY = BUILDER
		.comment("Refuse connections that do not come from a private (home network) address.",
			"This is a safety net, not a firewall: a reverse proxy or some Docker setups can make outside traffic look local.",
			"Traffic is plain HTTP, so put it behind HTTPS or a VPN before using it away from home.")
		.define("localNetworkOnly", true);

	public static final ModConfigSpec.ConfigValue<String> PUBLIC_ADDRESS = BUILDER
		.comment("The full address players should open on their phones, such as \"https://offsite.example.com\".",
			"Only used to show it in the game. Leave it empty to show the port instead.")
		.define("publicAddress", "");

	public static final ModConfigSpec.BooleanValue OPERATORS_ONLY = BUILDER
		.comment("Only operators can use the Off-Site Link item, or a phone linked with it.")
		.define("operatorsOnly", false);

	public static final ModConfigSpec SPEC = BUILDER.build();
}
