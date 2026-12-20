package com.windanesz.brume.fog;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.windanesz.brume.Brume;
import com.windanesz.brume.integration.hyxcate.BrumeHyxcateIntegration;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.event.FMLInterModComms;
import org.apache.commons.io.IOUtils;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Defaults (ours and IMC ones) are written to config/brume/profiles if missing, so deleting one
// just brings it back; "enabled": false is the way to turn one off.
public final class FogProfileFiles {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Map<String, JsonObject> defaults = new LinkedHashMap<>();
	// in assets/brume/profiles; a jar's folders can't be listed reliably
	private static final String[] BUILT_IN = {"swamp", "extreme_hills", "morning_fog", "desert", "ocean_storm", "snowstorm", "nether"};
	static final String[] HYXCATE_BUILT_IN = {"full_moon", "blue_moon", "blood_moon", "star_shower", "red_giant", "grim_eclipse"};

	static {
		for (String name : BUILT_IN) addBuiltIn(name);
		// they would never show without their events, so only players with Hyxcate get the files
		if (BrumeHyxcateIntegration.isLoaded()) {
			for (String name : HYXCATE_BUILT_IN) addBuiltIn(name);
		}
		if (Loader.isModLoaded("arsmagica2")) {
			addBuiltIn("witchwood_forest");
		}
	}

	private static void addBuiltIn(String name) {
		String path = "/assets/" + Brume.MODID + "/profiles/" + name + ".json";
		try (InputStream in = FogProfileFiles.class.getResourceAsStream(path)) {
			if (in == null) throw new IOException("missing from the jar");
			addDefault(Brume.MODID, IOUtils.toString(in, StandardCharsets.UTF_8));
		} catch (IOException e) {
			if (Brume.logger != null)
				Brume.logger.error("Could not read the built-in fog profile {}: {}", path, e.getMessage());
		}
	}

	private FogProfileFiles() {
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

	public static synchronized void addDefault(String modid, String jsonText) {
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

	// File name (without .json) to its JSON, alphabetically. Files that aren't JSON objects are logged and left out.
	// Synchronized because in single player the client and the integrated server both read the folder.
	public static synchronized Map<String, JsonObject> read(Problems problems) {
		Map<String, JsonObject> result = new LinkedHashMap<>();
		File dir = new File(Loader.instance().getConfigDir(), Brume.MODID + "/profiles");
		if (!dir.isDirectory() && !dir.mkdirs()) {
			problems.error("Could not create {}; using no fog profiles", dir);
			return result;
		}
		writeDefaults(dir, problems);
		File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
		if (files == null) return result;
		Arrays.sort(files);
		for (File file : files) {
			String name = file.getName().substring(0, file.getName().length() - 5);
			try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
				JsonElement json = new JsonParser().parse(reader);
				if (!json.isJsonObject()) throw new IllegalArgumentException("a profile must be a JSON object, not " + json);
				result.put(name, json.getAsJsonObject());
			} catch (IOException | RuntimeException e) {
				problems.error("Skipped fog profile {}: {}", file.getName(), e.getMessage());
			}
		}
		return result;
	}

	private static void writeDefaults(File dir, Problems problems) {
		for (Map.Entry<String, JsonObject> entry : defaults.entrySet()) {
			File file = new File(dir, entry.getKey() + ".json");
			if (file.exists()) continue;
			try (Writer writer = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8)) {
				GSON.toJson(entry.getValue(), writer);
			} catch (IOException e) {
				problems.error("Could not write the default fog profile {}", file, e);
			}
		}
	}

	static int defaultCount() {
		return defaults.size();
	}

	// Logs while counting, so a reload can tell the player whether anything went wrong
	public static final class Problems {

		private int errors, warnings;

		public void error(String message, Object... params) {
			Brume.logger.error(message, params);
			errors++;
		}

		public void warn(String message, Object... params) {
			Brume.logger.warn(message, params);
			warnings++;
		}

		public String summary() {
			return summary(errors, warnings);
		}

		static String summary(int errors, int warnings) {
			if (errors == 0 && warnings == 0) return "no errors";
			if (warnings == 0) return count(errors, "error");
			if (errors == 0) return count(warnings, "warning");
			return count(errors, "error") + " and " + count(warnings, "warning");
		}

		private static String count(int n, String noun) {
			return n + " " + noun + (n == 1 ? "" : "s");
		}

		public boolean any() {
			return errors > 0 || warnings > 0;
		}
	}
}
