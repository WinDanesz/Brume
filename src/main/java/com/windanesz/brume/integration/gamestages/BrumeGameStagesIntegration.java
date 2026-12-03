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

import javax.annotation.Nullable;
import java.util.function.Predicate;

public final class BrumeGameStagesIntegration {

	public static final String GAMESTAGES_MOD_ID = "gamestages";

	private static boolean loaded;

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

	// Works on both sides: on the client GameStages reads the stages the server synced
	public static Predicate<String> stagesOf(@Nullable EntityPlayer player) {
		if (player == null || !enabled()) return stage -> false;
		return stage -> GameStageHelper.hasStage(player, stage);
	}

	@Mod.EventBusSubscriber(modid = Brume.MODID, value = Side.CLIENT)
	public static final class ClientEvents {

		// Polling rather than StagesSyncedEvent also catches the config toggle and leaving a server
		private static final int CHECK_TICKS = 20;

		private static int ticks;

		@SubscribeEvent
		public static void onClientTick(TickEvent.ClientTickEvent event) {
			if (event.phase != TickEvent.Phase.END || !FogProfiles.usesStages() || ++ticks % CHECK_TICKS != 0) return;
			FogProfiles.updateStages(stagesOf(Minecraft.getMinecraft().player));
		}
	}
}
