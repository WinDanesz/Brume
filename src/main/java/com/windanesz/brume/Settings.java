package com.windanesz.brume;

import net.minecraftforge.common.config.Config;
import net.minecraftforge.common.config.ConfigManager;
import net.minecraftforge.fml.client.event.ConfigChangedEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

@Config(modid = Brume.MODID, name = "Brume")
public final class Settings {

    @Config.Name("General Settings")
    @Config.LangKey("settings." + Brume.MODID + ":general_settings")
    public static GeneralSettings generalSettings = new GeneralSettings();

    private Settings() {
    } // no instances

    public static class GeneralSettings {

        @Config.Name("Enable Fog")
        @Config.Comment("Turns all of Brume's fog on or off. The fogs themselves are JSON files in config/brume/profiles.")
        public boolean enable_fog = true;

        @Config.Name("Quality")
        @Config.Comment("Most samples taken along each view ray. Lower is faster, but the mist turns grainier.")
        @Config.RangeInt(min = 8, max = 64)
        public int max_steps = 40;

        @Config.Name("Fog Distance")
        @Config.Comment("How far away, in blocks, mist is drawn. Never past the render distance. Farther costs more, and the mist far away turns grainier unless Quality goes up too.")
        @Config.RangeInt(min = 32, max = 512)
        public int max_distance = 512;

        @Config.Name("Density Scale")
        @Config.Comment("Multiplies the thickness of every fog. 0.5 halves it, 2 doubles it.")
        @Config.RangeDouble(min = 0.0, max = 4.0)
        public double density_scale = 1.0;

        @Config.Name("Patchiness")
        @Config.Comment("How much the mist breaks up into separate banks. 0 is an even blanket, 1 is each fog's own look, 2 is the patchiest.")
        @Config.RangeDouble(min = 0.0, max = 2.0)
        public double patchiness = 1.0;

        @Config.Name("Sun Glow")
        @Config.Comment("Multiplies how much mist lights up toward the sun and moon. 0 turns the glow off.")
        @Config.RangeDouble(min = 0.0, max = 2.0)
        public double sun_glow = 1.0;

        @Config.Name("Sun Haze")
        @Config.Comment("A faint glow toward the low sun and moon over distant land, in every biome and without adding any fog. 0 turns it off.")
        @Config.RangeDouble(min = 0.0, max = 2.0)
        public double sun_haze = 0.25;

        @Config.Name("Sea Effects")
        @Config.Comment("Waves, shore foam and spray drawn over the ocean. Off skips them entirely.")
        public boolean sea_effects = true;

        @Config.Name("Sea Waves")
        @Config.Comment("Swells, sun glints and, in storms, foam drawn over open ocean at sea level. The water itself stays flat. 0 turns them off.")
        @Config.RangeDouble(min = 0.0, max = 2.0)
        public double sea_waves = 1.0;

        @Config.Name("Fog Effects")
        @Config.Comment("Gives players the \"effects\" and \"damage\" of the fog they stand in, and mobs too where a profile has \"affects_mobs\". These go by the server's own profiles, and only players with Brume get them. Off turns them off for everyone on this server.")
        public boolean fog_effects = true;

        @Config.Name("GameStages Integration")
        @Config.Comment("Lets fog profiles show or hide their mist by the player's GameStages, through \"stages\" and \"not_stages\". When off, or without GameStages, the player counts as having no stages.")
        public boolean gamestages_integration = true;

        @Config.Name("Serene Seasons Integration")
        @Config.Comment("Lets fog profiles change with Serene Seasons' seasons, through \"seasons\" and \"season_multiplier\". When off, or without Serene Seasons, both are ignored.")
        public boolean sereneseasons_integration = true;

        @Config.Name("Hyxcate Integration")
        @Config.Comment("Lets fog profiles change with Hyxcate's lunar and solar events, through \"events\" and \"event_multiplier\". When off, or without Hyxcate, no event ever runs, so profiles with \"events\" stay hidden.")
        public boolean hyxcate_integration = true;
    }

    @Mod.EventBusSubscriber(modid = Brume.MODID)
    private static class EventHandler {

        @SubscribeEvent
        public static void onConfigChanged(ConfigChangedEvent.OnConfigChangedEvent event) {
            if (event.getModID().equals(Brume.MODID)) {
                ConfigManager.sync(Brume.MODID, Config.Type.INSTANCE);
            }
        }
    }
}
