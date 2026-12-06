package com.windanesz.brume.packet;

import com.windanesz.brume.Brume;
import com.windanesz.brume.fog.FogArea;
import io.netty.buffer.ByteBuf;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * <b>[Server -> Client]</b> Every fog area on the server, with the JSON of each profile they use, so players don't
 * need the server's profile files. Sent on login and whenever the areas or the server's profiles change.
 */
public class PacketSyncFogAreas implements IMessageHandler<PacketSyncFogAreas.Message, IMessage> {

	@Override
	public IMessage onMessage(Message message, MessageContext ctx) {
		if (ctx.side.isClient()) Brume.proxy.handleFogAreasPacket(message);
		return null;
	}

	public static class Message implements IMessage {

		public List<FogArea> areas = new ArrayList<>();
		// profile name to its JSON text
		public Map<String, String> profiles = new LinkedHashMap<>();

		public Message() {
		}

		public Message(List<FogArea> areas, Map<String, String> profiles) {
			this.areas = areas;
			this.profiles = profiles;
		}

		@Override
		public void fromBytes(ByteBuf buf) {
			int areaCount = buf.readInt();
			for (int i = 0; i < areaCount; i++) areas.add(FogArea.fromBytes(buf));
			int profileCount = buf.readInt();
			for (int i = 0; i < profileCount; i++) {
				String name = ByteBufUtils.readUTF8String(buf);
				int length = buf.readInt();
				// the channel is registered both ways, so a forged length mustn't make the server allocate gigabytes
				if (length < 0 || length > buf.readableBytes()) throw new IndexOutOfBoundsException("Bad fog profile length " + length);
				byte[] json = new byte[length];
				buf.readBytes(json);
				profiles.put(name, new String(json, StandardCharsets.UTF_8));
			}
		}

		@Override
		public void toBytes(ByteBuf buf) {
			buf.writeInt(areas.size());
			for (FogArea area : areas) area.toBytes(buf);
			buf.writeInt(profiles.size());
			for (Map.Entry<String, String> profile : profiles.entrySet()) {
				ByteBufUtils.writeUTF8String(buf, profile.getKey());
				// writeUTF8String stops at 16 KB, and a profile with a long biome list can be bigger
				byte[] json = profile.getValue().getBytes(StandardCharsets.UTF_8);
				buf.writeInt(json.length);
				buf.writeBytes(json);
			}
		}
	}
}
