package com.windanesz.brume;

import com.windanesz.brume.command.CommandBrume;
import com.windanesz.brume.fog.FogAreaManager;
import com.windanesz.brume.fog.FogProfileFiles;
import com.windanesz.brume.integration.gamestages.BrumeGameStagesIntegration;
import com.windanesz.brume.integration.hyxcate.BrumeHyxcateIntegration;
import com.windanesz.brume.integration.sereneseasons.BrumeSereneSeasonsIntegration;
import com.windanesz.brume.packet.ModPacketHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLInterModComms;
import net.minecraftforge.fml.common.event.FMLLoadCompleteEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import org.apache.logging.log4j.Logger;

// Either side works alone: a server without Brume just has no fog areas, and players without it see no fog
@Mod(modid = Tags.MOD_ID, name = Tags.MOD_NAME, version = Tags.VERSION,
		dependencies = "after:gamestages;after:sereneseasons;after:nyx", acceptableRemoteVersions = "*", acceptedMinecraftVersions = "[1.12.2]")
public class Brume {

	public static final String MODID = Tags.MOD_ID;
	public static final String NAME = Tags.MOD_NAME;

	// The message value is the profile's JSON plus a "name" field
	public static final String IMC_PROFILE = "profile";

	public static Logger logger;

	@Mod.Instance(Tags.MOD_ID)
	public static Brume instance;

	@SidedProxy(clientSide = "com.windanesz.brume.client.ClientProxy", serverSide = "com.windanesz.brume.CommonProxy")
	public static CommonProxy proxy;

	@Mod.EventHandler
	public void preInit(FMLPreInitializationEvent event) {
		logger = event.getModLog();
		BrumeGameStagesIntegration.init();
		BrumeSereneSeasonsIntegration.init();
		BrumeHyxcateIntegration.init();
	}

	@Mod.EventHandler
	public void init(FMLInitializationEvent event) {
		ModPacketHandler.initPackets();
		proxy.init();
	}

	@Mod.EventHandler
	public void receiveMessages(FMLInterModComms.IMCEvent event) {
		FogProfileFiles.receiveMessages(event.getMessages());
	}

	// Cave biome mods add the CAVE type late, so match biomes only once every mod is done
	@Mod.EventHandler
	public void loadComplete(FMLLoadCompleteEvent event) {
		// messages sent during postInit miss the IMC event
		FogProfileFiles.receiveMessages(FMLInterModComms.fetchRuntimeMessages(this));
		proxy.loadProfiles();
	}

	@Mod.EventHandler
	public void serverStarting(FMLServerStartingEvent event) {
		FogAreaManager.loadProfiles();
		event.registerServerCommand(new CommandBrume());
	}
}
