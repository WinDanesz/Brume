package com.windanesz.brume.client;

import com.windanesz.brume.CommonProxy;
import com.windanesz.brume.client.command.CommandBrume;
import com.windanesz.brume.packet.PacketSyncFogAreas;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.ClientCommandHandler;

public class ClientProxy extends CommonProxy {

	@Override
	public void init() {
		ClientCommandHandler.instance.registerCommand(new CommandBrume());
		FogRenderer.init();
	}

	@Override
	public void loadProfiles() {
		FogProfiles.load();
	}

	@Override
	public void handleFogAreasPacket(PacketSyncFogAreas.Message message) {
		Minecraft.getMinecraft().addScheduledTask(() -> FogProfiles.setServerAreas(message.areas, message.profiles));
	}
}
