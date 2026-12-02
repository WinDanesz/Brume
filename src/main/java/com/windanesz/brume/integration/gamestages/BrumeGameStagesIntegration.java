package com.windanesz.brume.integration.gamestages;

import com.windanesz.brume.Brume;
import com.windanesz.brume.Settings;
import com.windanesz.brume.client.FogProfiles;
import net.darkhax.gamestages.GameStageHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

@Mod.EventBusSubscriber(modid = Brume.MODID, value = Side.CLIENT)
public final class BrumeGameStagesIntegration {

	public static final String GAMESTAGES_MOD_ID = "gamestages";
	// Polling rather than StagesSyncedEvent also catches the config toggle and leaving a server
	private static final int CHECK_TICKS = 20;

	private static boolean loaded;
	private static int ticks;

	private BrumeGameStagesIntegration() {
	} // no instances

	public static void init() {
		loaded = Loader.isModLoaded(GAMESTAGES_MOD_ID);
	}

	public static boolean isLoaded() {
		return loaded;
	}

	public static boolean enabled() {
		return Settings.generalSettings.gamestages_integration && loaded;
	}

	@SubscribeEvent
	public static void onClientTick(TickEvent.ClientTickEvent event) {
		if (event.phase != TickEvent.Phase.END || !FogProfiles.usesStages() || ++ticks % CHECK_TICKS != 0) return;
		EntityPlayer player = Minecraft.getMinecraft().player;
		if (player == null || !enabled()) {
			FogProfiles.updateStages(stage -> false);
		} else {
			FogProfiles.updateStages(stage -> GameStageHelper.hasStage(player, stage));
		}
	}
}
