package com.windanesz.brume.integration.hyxcate;

import com.windanesz.brume.Brume;
import com.windanesz.brume.Settings;
import com.windanesz.brume.client.FogProfiles;
import de.ellpeck.nyx.capability.NyxWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public final class BrumeHyxcateIntegration {

	public static final String HYXCATE_MOD_ID = "nyx";

	private static boolean loaded;

	private BrumeHyxcateIntegration() {
	} // no instances

	public static void init() {
		// Ellpeck's original Nyx has the same mod ID but none of Hyxcate's classes
		loaded = Loader.isModLoaded(HYXCATE_MOD_ID)
				&& BrumeHyxcateIntegration.class.getClassLoader().getResource("de/ellpeck/nyx/capability/NyxWorld.class") != null;
	}

	public static boolean isLoaded() {
		return loaded;
	}

	public static boolean enabled() {
		return Settings.generalSettings.hyxcate_integration && loaded;
	}

	public static Set<String> runningEvents(@Nullable World world) {
		return world == null || !enabled() ? Collections.emptySet() : Events.running(world);
	}

	// Kept apart so this class loads without Hyxcate
	private static final class Events {

		static Set<String> running(World world) {
			// null in dimensions Hyxcate leaves alone
			NyxWorld nyx = NyxWorld.get(world);
			if (nyx == null) return Collections.emptySet();
			Set<String> events = new HashSet<>();
			if (nyx.currentLunarEvent != null) events.add(nyx.currentLunarEvent.name);
			if (nyx.currentSolarEvent != null) events.add(nyx.currentSolarEvent.name);
			return events;
		}
	}

	@Mod.EventBusSubscriber(modid = Brume.MODID, value = Side.CLIENT)
	public static final class ClientEvents {

		// every tick, since the multiplier fades in and out
		@SubscribeEvent
		public static void onClientTick(TickEvent.ClientTickEvent event) {
			if (event.phase != TickEvent.Phase.END || !FogProfiles.usesEvents()) return;
			FogProfiles.updateEvents(runningEvents(Minecraft.getMinecraft().world));
		}
	}
}
