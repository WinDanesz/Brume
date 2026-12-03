package com.windanesz.brume.packet;

import com.windanesz.brume.Brume;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

public final class ModPacketHandler {

	public static SimpleNetworkWrapper net;
	private static int nextPacketId = 0;

	private ModPacketHandler() {
	} // no instances

	public static void initPackets() {
		net = NetworkRegistry.INSTANCE.newSimpleChannel(Brume.MODID.toUpperCase());
		registerMessage(PacketSyncFogAreas.class, PacketSyncFogAreas.Message.class);
	}

	private static <REQ extends IMessage, REPLY extends IMessage> void registerMessage(
			Class<? extends IMessageHandler<REQ, REPLY>> packet, Class<REQ> message) {
		net.registerMessage(packet, message, nextPacketId, Side.CLIENT);
		net.registerMessage(packet, message, nextPacketId, Side.SERVER);
		nextPacketId++;
	}
}
