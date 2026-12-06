package com.windanesz.brume.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.windanesz.brume.Brume;
import com.windanesz.brume.fog.FogArea;
import com.windanesz.brume.fog.FogProfile;
import com.windanesz.brume.fog.FogProfileFiles;
import com.windanesz.brume.integration.gamestages.BrumeGameStagesIntegration;
import com.windanesz.brume.integration.hyxcate.BrumeHyxcateIntegration;
import com.windanesz.brume.integration.sereneseasons.BrumeSereneSeasonsIntegration;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.common.BiomeDictionary;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.Side;

import javax.annotation.Nullable;
import java.util.*;
import java.util.function.Predicate;

// The player's own profiles from config/brume/profiles, then the profiles of the server's fog areas. A server
// profile only shows inside areas, and wins there over a player's profile of the same name.
@Mod.EventBusSubscriber(modid = Brume.MODID, value = Side.CLIENT)
public final class FogProfiles {

	private static List<FogProfile> localProfiles = Collections.emptyList();
	private static List<FogProfile> serverProfiles = Collections.emptyList();
	private static List<FogProfile> profiles = Collections.emptyList();
	// indices into profiles
	private static Map<Biome, int[]> byBiome = new IdentityHashMap<>();
	private static List<FogArea> areas = Collections.emptyList();
	// per area, an index into profiles or -1 when the server sent no such profile
	private static int[] areaProfiles = new int[0];
	private static boolean serverHasBrume;
	private static Predicate<String> hasStage = stage -> false;
	// below 0 when there are no seasons here
	private static float seasonPosition = -1f;
	@Nullable
	private static Set<String> seasonNow;
	// Hyxcate's events: the ones running now, and each one's fade from 0 to 1, kept while it fades out
	private static Set<String> eventsNow = Collections.emptySet();
	private static final Map<String, Float> eventWeights = new HashMap<>();
	private static final Map<String, Float> eventWeightsView = Collections.unmodifiableMap(eventWeights);
	// as Hyxcate fades its sky, over five seconds
	private static final float EVENT_FADE = 0.01f;
	// per profile, whether the player's stages, the season and the events let it show
	private static boolean[] allowed = new boolean[0];
	private static boolean usesStages, usesSeasons, usesEvents;
	private static int generation;

	private FogProfiles() {
	} // no instances

	public static FogProfileFiles.Problems load() {
		FogProfileFiles.Problems problems = new FogProfileFiles.Problems();
		Set<String> knownTypes = new HashSet<>();
		for (BiomeDictionary.Type type : BiomeDictionary.Type.getAll()) knownTypes.add(type.getName());
		List<FogProfile> loaded = new ArrayList<>();
		for (Map.Entry<String, JsonObject> entry : FogProfileFiles.read(problems).entrySet()) {
			String file = entry.getKey() + ".json";
			try {
				FogProfile profile = FogProfile.parse(entry.getKey(), entry.getValue());
				// only warnings: biomes and types of mods that aren't installed are fine to name
				for (String type : profile.biomeTypes) {
					if (!knownTypes.contains(type)) {
						problems.warn("Fog profile {} names the biome type {}, which no installed mod adds", file, type);
					}
				}
				for (ResourceLocation id : profile.biomeIds) {
					String namespace = id.getNamespace();
					if (!ForgeRegistries.BIOMES.containsKey(id) && (namespace.equals("minecraft") || Loader.isModLoaded(namespace))) {
						problems.warn("Fog profile {} names the biome {}, which doesn't exist", file, id);
					}
				}
				if (!profile.enabled) continue;
				warnAboutMissingMods(file, profile, problems);
				if (loaded.size() >= FogGrid.MAX_PROFILES) {
					problems.error("Skipped fog profile {}: Brume can only use {} profiles at once", file, FogGrid.MAX_PROFILES);
					continue;
				}
				loaded.add(profile);
			} catch (RuntimeException e) {
				problems.error("Skipped fog profile {}: {}", file, e.getMessage());
			}
		}
		localProfiles = Collections.unmodifiableList(loaded);
		rebuild();
		Brume.logger.info("Loaded {} fog profiles covering {} biomes", loaded.size(), byBiome.size());
		return problems;
	}

	private static void warnAboutMissingMods(String source, FogProfile profile, FogProfileFiles.Problems problems) {
		if (profile.usesStages() && !BrumeGameStagesIntegration.isLoaded()) {
			problems.warn("Fog profile {} uses stages, but GameStages isn't installed, so the player counts as having none", source);
		}
		if (profile.usesSeasons() && !BrumeSereneSeasonsIntegration.isLoaded()) {
			problems.warn("Fog profile {} uses seasons, but Serene Seasons isn't installed, so they are ignored", source);
		}
		if (profile.usesEvents() && !BrumeHyxcateIntegration.isLoaded()) {
			problems.warn("Fog profile {} uses events, but Hyxcate isn't installed, so none ever run", source);
		}
	}

	public static void setServerAreas(List<FogArea> newAreas, Map<String, String> profileJson) {
		List<FogProfile> parsed = new ArrayList<>();
		for (Map.Entry<String, String> entry : profileJson.entrySet()) {
			try {
				FogProfile profile = FogProfile.parseFromServer(entry.getKey(), new JsonParser().parse(entry.getValue()).getAsJsonObject());
				warnAboutMissingMods("from the server, " + entry.getKey() + ",", profile, new FogProfileFiles.Problems());
				parsed.add(profile);
			} catch (RuntimeException e) {
				Brume.logger.error("Skipped the server's fog profile {}: {}", entry.getKey(), e.getMessage());
			}
		}
		serverProfiles = Collections.unmodifiableList(parsed);
		areas = Collections.unmodifiableList(new ArrayList<>(newAreas));
		serverHasBrume = true;
		rebuild();
	}

	private static void clearServerAreas() {
		boolean had = serverHasBrume || !areas.isEmpty();
		serverProfiles = Collections.emptyList();
		areas = Collections.emptyList();
		serverHasBrume = false;
		if (had) rebuild();
	}

	@SubscribeEvent
	public static void onDisconnect(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
		// fired on the network thread
		Minecraft.getMinecraft().addScheduledTask(FogProfiles::clearServerAreas);
	}

	private static void rebuild() {
		List<FogProfile> all = new ArrayList<>(localProfiles);
		Map<String, Integer> serverIndex = new HashMap<>();
		for (FogProfile profile : serverProfiles) {
			if (all.size() >= FogGrid.MAX_PROFILES) {
				Brume.logger.error("Skipped the server's fog profile {}: Brume can only use {} profiles at once", profile.name, FogGrid.MAX_PROFILES);
				continue;
			}
			serverIndex.put(profile.name, all.size());
			all.add(profile);
		}
		profiles = Collections.unmodifiableList(all);
		byBiome = FogProfile.matchBiomes(localProfiles);
		areaProfiles = new int[areas.size()];
		for (int i = 0; i < areaProfiles.length; i++) {
			Integer index = serverIndex.get(areas.get(i).profile);
			areaProfiles[i] = index == null ? -1 : index;
		}
		allowed = computeAllowed(profiles);
		usesStages = profiles.stream().anyMatch(FogProfile::usesStages);
		usesSeasons = profiles.stream().anyMatch(FogProfile::usesSeasons);
		usesEvents = profiles.stream().anyMatch(FogProfile::usesEvents);
		generation++;
	}

	public static boolean usesStages() {
		return usesStages;
	}

	public static boolean usesSeasons() {
		return usesSeasons;
	}

	public static float seasonPosition() {
		return seasonPosition;
	}

	public static boolean usesEvents() {
		return usesEvents;
	}

	public static Set<String> eventsNow() {
		return eventsNow;
	}

	public static Map<String, Float> eventWeights() {
		return eventWeightsView;
	}

	public static void updateStages(Predicate<String> hasStage) {
		FogProfiles.hasStage = hasStage;
		refreshAllowed();
	}

	public static void updateSeason(float position) {
		seasonPosition = position;
		seasonNow = position < 0f ? null : FogProfile.seasonNamesAt(position);
		refreshAllowed();
	}

	public static void updateEvents(Set<String> running) {
		Set<String> fadingBefore = new HashSet<>(eventWeights.keySet());
		for (String event : running) eventWeights.putIfAbsent(event, 0f);
		Iterator<Map.Entry<String, Float>> it = eventWeights.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<String, Float> weight = it.next();
			float w = weight.getValue() + (running.contains(weight.getKey()) ? EVENT_FADE : -EVENT_FADE);
			if (w <= 0f) it.remove();
			else weight.setValue(Math.min(1f, w));
		}
		eventsNow = Collections.unmodifiableSet(new HashSet<>(running));
		// an event's profiles stay while it fades out
		if (!eventWeights.keySet().equals(fadingBefore)) refreshAllowed();
	}

	// The fog grids cache which profile each column uses, so a change in what's allowed has to reset them
	private static void refreshAllowed() {
		boolean[] now = computeAllowed(profiles);
		if (!Arrays.equals(now, allowed)) {
			allowed = now;
			generation++;
		}
	}

	private static boolean[] computeAllowed(List<FogProfile> profiles) {
		boolean[] result = new boolean[profiles.size()];
		for (int i = 0; i < result.length; i++) {
			FogProfile profile = profiles.get(i);
			result[i] = profile.allowedByStages(hasStage) && profile.allowedBySeason(seasonNow) && profile.allowedByEvent(eventWeights.keySet());
		}
		return result;
	}

	// Only profiles that apply here compete, so a Nether-only or cave profile can't hide a surface one
	// -1 for none, else an index into all()
	public static int indexOf(Biome biome, int dimension, boolean cave) {
		int[] matches = byBiome.get(biome);
		if (matches == null) return -1;
		for (int i : matches) {
			FogProfile profile = profiles.get(i);
			if ((profile.heightMode == FogProfile.HeightMode.CAVE) == cave && profile.appliesIn(dimension) && allowed[i]) return i;
		}
		return -1;
	}

	// The newest area wins; one held back by stages, the season or the events lets the next one, or the biome, show instead.
	// -1 for none, else an index into all()
	public static int areaIndexAt(int dimension, int x, int z, boolean cave) {
		for (int a = areas.size() - 1; a >= 0; a--) {
			int i = areaProfiles[a];
			if (i < 0 || !areas.get(a).contains(dimension, x, z)) continue;
			if ((profiles.get(i).heightMode == FogProfile.HeightMode.CAVE) == cave && allowed[i]) return i;
		}
		return -1;
	}

	public static List<FogArea> areasAt(int dimension, int x, int z) {
		List<FogArea> found = new ArrayList<>();
		for (FogArea area : areas) {
			if (area.contains(dimension, x, z)) found.add(area);
		}
		return found;
	}

	public static boolean hasAreaProfile(FogArea area) {
		int a = areas.indexOf(area);
		return a >= 0 && areaProfiles[a] >= 0;
	}

	public static boolean serverHasBrume() {
		return serverHasBrume;
	}

	public static List<FogProfile> heldBack(Biome biome, int dimension, boolean cave) {
		int[] matches = byBiome.get(biome);
		if (matches == null) return Collections.emptyList();
		List<FogProfile> held = new ArrayList<>();
		for (int i : matches) {
			FogProfile profile = profiles.get(i);
			if ((profile.heightMode == FogProfile.HeightMode.CAVE) == cave && profile.appliesIn(dimension) && !allowed[i]) held.add(profile);
		}
		return held;
	}

	@Nullable
	public static FogProfile get(Biome biome, int dimension, boolean cave) {
		int i = indexOf(biome, dimension, cave);
		return i < 0 ? null : profiles.get(i);
	}

	public static List<FogProfile> all() {
		return profiles;
	}

	public static int generation() {
		return generation;
	}
}
