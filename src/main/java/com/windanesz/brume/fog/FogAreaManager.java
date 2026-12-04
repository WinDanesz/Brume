package com.windanesz.brume.fog;

import com.google.gson.JsonObject;
import com.windanesz.brume.Brume;
import com.windanesz.brume.packet.ModPacketHandler;
import com.windanesz.brume.packet.PacketSyncFogAreas;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.network.handshake.NetworkDispatcher;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// The server's fog areas, kept in the world save. The last area added wins where areas overlap.
@Mod.EventBusSubscriber(modid = Brume.MODID)
public class FogAreaManager extends WorldSavedData {

	private static final String DATA_NAME = Brume.MODID + "_areas";
	// enabled profiles from the server's own config/brume/profiles
	private static Map<String, JsonObject> profiles = Collections.emptyMap();

	private final Map<String, FogArea> areas = new LinkedHashMap<>();

	public FogAreaManager(String name) {
		super(name);
	}

	public static FogAreaManager get(MinecraftServer server) {
		// the overworld's storage is shared by every dimension
		MapStorage storage = server.getWorld(0).getMapStorage();
		FogAreaManager data = (FogAreaManager) storage.getOrLoadData(FogAreaManager.class, DATA_NAME);
		if (data == null) {
			data = new FogAreaManager(DATA_NAME);
			storage.setData(DATA_NAME, data);
		}
		return data;
	}

	public static FogProfileFiles.Problems loadProfiles() {
		FogProfileFiles.Problems problems = new FogProfileFiles.Problems();
		Map<String, JsonObject> loaded = new LinkedHashMap<>();
		List<FogProfile> parsed = new ArrayList<>();
		for (Map.Entry<String, JsonObject> entry : FogProfileFiles.read(problems).entrySet()) {
			try {
				FogProfile profile = FogProfile.parse(entry.getKey(), entry.getValue());
				if (!profile.enabled) continue;
				loaded.put(entry.getKey(), entry.getValue());
				parsed.add(profile);
			} catch (RuntimeException e) {
				problems.error("Skipped fog profile {}.json: {}", entry.getKey(), e.getMessage());
			}
		}
		profiles = loaded;
		FogEffects.setProfiles(parsed, problems);
		return problems;
	}

	public static Collection<String> profileNames() {
		return profiles.keySet();
	}

	public static boolean hasProfile(String name) {
		return profiles.containsKey(name);
	}

	public Collection<FogArea> areas() {
		return Collections.unmodifiableCollection(areas.values());
	}

	@Nullable
	public FogArea area(String name) {
		return areas.get(name);
	}

	// An area of the same name is replaced, and the new one goes on top of the others
	public void add(MinecraftServer server, FogArea area) {
		areas.remove(area.name);
		areas.put(area.name, area);
		markDirty();
		syncAll(server);
	}

	public boolean remove(MinecraftServer server, String name) {
		if (areas.remove(name) == null) return false;
		markDirty();
		syncAll(server);
		return true;
	}

	public int removeAll(MinecraftServer server, @Nullable Integer dimension) {
		List<String> removed = new ArrayList<>();
		for (FogArea area : areas.values()) {
			if (dimension == null || area.dimension == dimension) removed.add(area.name);
		}
		if (removed.isEmpty()) return 0;
		for (String name : removed) areas.remove(name);
		markDirty();
		syncAll(server);
		return removed.size();
	}

	public void syncAll(MinecraftServer server) {
		PacketSyncFogAreas.Message message = message();
		for (EntityPlayerMP player : server.getPlayerList().getPlayers()) {
			if (hasBrume(player)) ModPacketHandler.net.sendTo(message, player);
		}
	}

	private PacketSyncFogAreas.Message message() {
		Map<String, String> used = new LinkedHashMap<>();
		for (FogArea area : areas.values()) {
			JsonObject json = profiles.get(area.profile);
			if (json != null) used.put(area.profile, json.toString());
		}
		return new PacketSyncFogAreas.Message(new ArrayList<>(areas.values()), used);
	}

	// Players without Brume, or with a vanilla client, never registered the channel
	static boolean hasBrume(EntityPlayerMP player) {
		if (player.connection == null) return false;
		if (player.connection.getNetworkManager().isLocalChannel()) return true;
		NetworkDispatcher dispatcher = NetworkDispatcher.get(player.connection.getNetworkManager());
		return dispatcher != null && dispatcher.getModList().containsKey(Brume.MODID);
	}

	@SubscribeEvent
	public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
		EntityPlayer player = event.player;
		if (!(player instanceof EntityPlayerMP) || player.getServer() == null || !hasBrume((EntityPlayerMP) player)) return;
		// even with no areas, so the client knows this server has Brume
		ModPacketHandler.net.sendTo(get(player.getServer()).message(), (EntityPlayerMP) player);
	}

	@Override
	public void readFromNBT(NBTTagCompound nbt) {
		areas.clear();
		NBTTagList list = nbt.getTagList("areas", Constants.NBT.TAG_COMPOUND);
		for (NBTBase tag : list) {
			FogArea area = FogArea.fromNBT((NBTTagCompound) tag);
			areas.put(area.name, area);
		}
	}

	@Override
	public NBTTagCompound writeToNBT(NBTTagCompound nbt) {
		NBTTagList list = new NBTTagList();
		for (FogArea area : areas.values()) list.appendTag(area.toNBT());
		nbt.setTag("areas", list);
		return nbt;
	}
}
