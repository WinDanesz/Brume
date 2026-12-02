package com.windanesz.brume.client;

import com.google.gson.*;
import com.windanesz.brume.Brume;
import com.windanesz.brume.integration.gamestages.BrumeGameStagesIntegration;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.common.BiomeDictionary;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.event.FMLInterModComms;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.apache.commons.io.IOUtils;

import javax.annotation.Nullable;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Predicate;

// Defaults (ours and IMC ones) are written to config/brume/profiles if missing, so deleting one
// just brings it back; "enabled": false is the way to turn one off.
public final class FogProfiles {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Map<String, JsonObject> defaults = new LinkedHashMap<>();
	// in assets/brume/profiles; a jar's folders can't be listed reliably
	private static final String[] BUILT_IN = {"swamp", "extreme_hills"};
	private static List<FogProfile> profiles = Collections.emptyList();
	// indices into profiles
	private static Map<Biome, int[]> byBiome = new IdentityHashMap<>();
	private static Predicate<String> hasStage = stage -> false;
	// per profile, whether the player's stages let it show
	private static boolean[] stageAllowed = new boolean[0];
	private static boolean usesStages;
	private static int generation;

	static {
		for (String name : BUILT_IN) {
			String path = "/assets/" + Brume.MODID + "/profiles/" + name + ".json";
			try (InputStream in = FogProfiles.class.getResourceAsStream(path)) {
				if (in == null) throw new IOException("missing from the jar");
				addDefault(Brume.MODID, IOUtils.toString(in, StandardCharsets.UTF_8));
			} catch (IOException e) {
				if (Brume.logger != null)
					Brume.logger.error("Could not read the built-in fog profile {}: {}", path, e.getMessage());
			}
		}
	}

	private FogProfiles() {
	} // no instances

	public static void receiveMessages(List<FMLInterModComms.IMCMessage> messages) {
		for (FMLInterModComms.IMCMessage message : messages) {
			if (Brume.IMC_PROFILE.equals(message.key) && message.isStringMessage()) {
				addDefault(message.getSender(), message.getStringValue());
			} else {
				Brume.logger.warn("Ignored a message from {} with key '{}'; Brume only takes string '{}' messages", message.getSender(), message.key, Brume.IMC_PROFILE);
			}
		}
	}

	public static void addDefault(String modid, String jsonText) {
		try {
			JsonObject json = parseMessage(jsonText);
			String name = json.remove("name").getAsString().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
			FogProfile.parse(name, json); // reject it now rather than write a broken file
			String fileName = modid.equals(Brume.MODID) ? name : modid + "_" + name;
			defaults.put(fileName, json);
		} catch (RuntimeException e) {
			if (Brume.logger != null)
				Brume.logger.error("Ignored a fog profile from {}: {}", modid, e.getMessage() == null ? e.toString() : e.getMessage());
		}
	}

	// Gson's own errors name neither the field nor the value
	static JsonObject parseMessage(String jsonText) {
		JsonElement parsed = new JsonParser().parse(jsonText);
		if (!parsed.isJsonObject())
			throw new IllegalArgumentException("a profile must be a JSON object like {\"name\": \"swamp\"}, not " + parsed);
		JsonObject json = parsed.getAsJsonObject();
		JsonElement name = json.get("name");
		if (name == null) throw new IllegalArgumentException("missing \"name\"");
		if (!name.isJsonPrimitive() || !name.getAsJsonPrimitive().isString())
			throw new IllegalArgumentException("\"name\" must be text in quotes, not " + name);
		return json;
	}

	public static void load() {
		File dir = new File(Loader.instance().getConfigDir(), Brume.MODID + "/profiles");
		if (!dir.isDirectory() && !dir.mkdirs()) {
			Brume.logger.error("Could not create {}; using no fog profiles", dir);
			return;
		}
		writeDefaults(dir);

		Set<String> knownTypes = new HashSet<>();
		for (BiomeDictionary.Type type : BiomeDictionary.Type.getAll()) knownTypes.add(type.getName());
		List<FogProfile> loaded = new ArrayList<>();
		File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
		if (files != null) {
			Arrays.sort(files);
			for (File file : files) {
				String name = file.getName().substring(0, file.getName().length() - 5);
				try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
					FogProfile profile = FogProfile.parse(name, new JsonParser().parse(reader).getAsJsonObject());
					// only warnings: biomes and types of mods that aren't installed are fine to name
					for (String type : profile.biomeTypes) {
						if (!knownTypes.contains(type)) {
							Brume.logger.warn("Fog profile {} names the biome type {}, which no installed mod adds", file.getName(), type);
						}
					}
					for (ResourceLocation id : profile.biomeIds) {
						String namespace = id.getNamespace();
						if (!ForgeRegistries.BIOMES.containsKey(id) && (namespace.equals("minecraft") || Loader.isModLoaded(namespace))) {
							Brume.logger.warn("Fog profile {} names the biome {}, which doesn't exist", file.getName(), id);
						}
					}
					if (!profile.enabled) continue;
					if (profile.usesStages() && !BrumeGameStagesIntegration.isLoaded()) {
						Brume.logger.warn("Fog profile {} uses stages, but GameStages isn't installed, so the player counts as having none", file.getName());
					}
					if (loaded.size() >= FogGrid.MAX_PROFILES) {
						Brume.logger.error("Skipped fog profile {}: Brume can only use {} profiles at once", file.getName(), FogGrid.MAX_PROFILES);
						continue;
					}
					loaded.add(profile);
				} catch (IOException | RuntimeException e) {
					Brume.logger.error("Skipped fog profile {}: {}", file.getName(), e.getMessage());
				}
			}
		}
		profiles = Collections.unmodifiableList(loaded);
		byBiome = matchBiomes(loaded);
		stageAllowed = stagesAllowed(loaded, hasStage);
		usesStages = loaded.stream().anyMatch(FogProfile::usesStages);
		generation++;
		Brume.logger.info("Loaded {} fog profiles covering {} biomes", loaded.size(), byBiome.size());
	}

	private static void writeDefaults(File dir) {
		for (Map.Entry<String, JsonObject> entry : defaults.entrySet()) {
			File file = new File(dir, entry.getKey() + ".json");
			if (file.exists()) continue;
			try (Writer writer = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8)) {
				GSON.toJson(entry.getValue(), writer);
			} catch (IOException e) {
				Brume.logger.error("Could not write the default fog profile {}", file, e);
			}
		}
	}

	public static boolean usesStages() {
		return usesStages;
	}

	// The fog grids cache which profile each column uses, so a change in stages has to reset them
	public static void updateStages(Predicate<String> hasStage) {
		FogProfiles.hasStage = hasStage;
		boolean[] allowed = stagesAllowed(profiles, hasStage);
		if (!Arrays.equals(allowed, stageAllowed)) {
			stageAllowed = allowed;
			generation++;
		}
	}

	private static boolean[] stagesAllowed(List<FogProfile> profiles, Predicate<String> hasStage) {
		boolean[] allowed = new boolean[profiles.size()];
		for (int i = 0; i < allowed.length; i++) allowed[i] = profiles.get(i).allowedByStages(hasStage);
		return allowed;
	}

	// An ID match beats a type match, which beats "*"; ties go to the first file alphabetically
	private static Map<Biome, int[]> matchBiomes(List<FogProfile> loaded) {
		Map<Biome, int[]> map = new IdentityHashMap<>();
		for (Biome biome : ForgeRegistries.BIOMES) {
			ResourceLocation id = biome.getRegistryName();
			Set<String> types = new HashSet<>();
			for (BiomeDictionary.Type type : BiomeDictionary.getTypes(biome)) types.add(type.getName());
			List<Integer> matches = new ArrayList<>();
			List<Integer> byType = new ArrayList<>();
			List<Integer> byWildcard = new ArrayList<>();
			for (int i = 0; i < loaded.size(); i++) {
				FogProfile profile = loaded.get(i);
				if (profile.biomeIds.contains(id)) matches.add(i);
				else if (!Collections.disjoint(types, profile.biomeTypes)) byType.add(i);
				else if (profile.allBiomes) byWildcard.add(i);
			}
			matches.addAll(byType);
			matches.addAll(byWildcard);
			if (!matches.isEmpty()) map.put(biome, matches.stream().mapToInt(Integer::intValue).toArray());
		}
		return map;
	}

	// Only profiles that apply here compete, so a Nether-only or cave profile can't hide a surface one
	// -1 for none, else an index into all()
	public static int indexOf(Biome biome, int dimension, boolean cave) {
		int[] matches = byBiome.get(biome);
		if (matches == null) return -1;
		for (int i : matches) {
			FogProfile profile = profiles.get(i);
			if ((profile.heightMode == FogProfile.HeightMode.CAVE) == cave && profile.appliesIn(dimension) && stageAllowed[i]) return i;
		}
		return -1;
	}

	public static List<FogProfile> heldBackByStages(Biome biome, int dimension, boolean cave) {
		int[] matches = byBiome.get(biome);
		if (matches == null) return Collections.emptyList();
		List<FogProfile> held = new ArrayList<>();
		for (int i : matches) {
			FogProfile profile = profiles.get(i);
			if ((profile.heightMode == FogProfile.HeightMode.CAVE) == cave && profile.appliesIn(dimension) && !stageAllowed[i]) held.add(profile);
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

	static int defaultCount() {
		return defaults.size();
	}

	public static int generation() {
		return generation;
	}
}
