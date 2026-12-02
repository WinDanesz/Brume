package com.windanesz.brume;

import com.windanesz.brume.client.FogProfiles;
import com.windanesz.brume.client.FogRenderer;
import com.windanesz.brume.client.command.CommandBrume;
import com.windanesz.brume.integration.gamestages.BrumeGameStagesIntegration;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLInterModComms;
import net.minecraftforge.fml.common.event.FMLLoadCompleteEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import org.apache.logging.log4j.Logger;

@Mod(modid = Tags.MOD_ID, name = Tags.MOD_NAME, version = Tags.VERSION, clientSideOnly = true,
		dependencies = "after:gamestages", acceptableRemoteVersions = "*", acceptedMinecraftVersions = "[1.12.2]")
public class Brume {

	public static final String MODID = Tags.MOD_ID;
	public static final String NAME = Tags.MOD_NAME;

	// The message value is the profile's JSON plus a "name" field
	public static final String IMC_PROFILE = "profile";

	public static Logger logger;

	@Mod.Instance(Tags.MOD_ID)
	public static Brume instance;

	@Mod.EventHandler
	public void preInit(FMLPreInitializationEvent event) {
		logger = event.getModLog();
		BrumeGameStagesIntegration.init();
	}

	@Mod.EventHandler
	public void init(FMLInitializationEvent event) {
		ClientCommandHandler.instance.registerCommand(new CommandBrume());
		FogRenderer.init();
	}

	@Mod.EventHandler
	public void receiveMessages(FMLInterModComms.IMCEvent event) {
		FogProfiles.receiveMessages(event.getMessages());
	}

	// Cave biome mods add the CAVE type late, so match biomes only once every mod is done
	@Mod.EventHandler
	public void loadComplete(FMLLoadCompleteEvent event) {
		// messages sent during postInit miss the IMC event
		FogProfiles.receiveMessages(FMLInterModComms.fetchRuntimeMessages(this));
		FogProfiles.load();
	}
}
