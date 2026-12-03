package com.windanesz.brume.integration.sereneseasons;

import com.windanesz.brume.Brume;
import com.windanesz.brume.Settings;
import com.windanesz.brume.client.FogProfiles;
import net.minecraft.client.Minecraft;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import sereneseasons.api.season.ISeasonState;
import sereneseasons.api.season.SeasonHelper;
import sereneseasons.config.SeasonsConfig;

@Mod.EventBusSubscriber(modid = Brume.MODID, value = Side.CLIENT)
public final class BrumeSereneSeasonsIntegration {

	public static final String SERENESEASONS_MOD_ID = "sereneseasons";
	// a sub-season lasts days, so once a second is plenty for both the filter and the multiplier
	private static final int CHECK_TICKS = 20;

	private static boolean loaded;
	private static int ticks;

	private BrumeSereneSeasonsIntegration() {
	} // no instances

	public static void init() {
		loaded = Loader.isModLoaded(SERENESEASONS_MOD_ID);
	}

	public static boolean isLoaded() {
		return loaded;
	}

	public static boolean enabled() {
		return Settings.generalSettings.sereneseasons_integration && loaded;
	}

	@SubscribeEvent
	public static void onClientTick(TickEvent.ClientTickEvent event) {
		if (event.phase != TickEvent.Phase.END || !FogProfiles.usesSeasons() || ++ticks % CHECK_TICKS != 0) return;
		World world = Minecraft.getMinecraft().world;
		FogProfiles.updateSeason(world == null || !enabled() ? -1f : Seasons.position(world));
	}

	// Kept apart so this class loads without Serene Seasons
	private static final class Seasons {

		static float position(World world) {
			if (!SeasonsConfig.isDimensionWhitelisted(world.provider.getDimension())) return -1f;
			ISeasonState state = SeasonHelper.getSeasonState(world);
			return (float) state.getSeasonCycleTicks() / state.getCycleDuration();
		}
	}
}
