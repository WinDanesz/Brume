package com.windanesz.brume.fog;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.MathHelper;

import java.util.*;
import java.util.function.Predicate;

public final class FogProfile {

	// Both go into 8-bit textures as a fraction of these
	public static final float MAX_DENSITY = 0.5f;
	public static final float MAX_SUN_GLOW = 2f;
	// heights get 10 bits in a packed fog grid column; Expanded World Height goes up to 512
	public static final int MAX_HEIGHT = 1024;
	public static final int DAY_TICKS = 24000;

	private static final List<String> FIELDS = Arrays.asList("enabled", "biomes", "dimensions", "color", "night_color",
			"density", "haze", "height_mode", "height", "top_y", "rain_multiplier", "dawn_multiplier", "sun_glow", "time_curve", "stages", "not_stages");
	public final String name;
	public final boolean enabled;
	public final List<ResourceLocation> biomeIds;
	// Names, not Types: Type.getType would register a new type for every typo
	public final List<String> biomeTypes;
	// "*": every biome, behind ID and type matches
	public final boolean allBiomes;
	// empty = every dimension
	public final List<Integer> dimensions;
	// GameStages: shown only with one of stages (if any), hidden with any of notStages
	public final List<String> stages;
	public final List<String> notStages;
	public final float[] color;
	public final float[] nightColor;
	public final float density;
	public final float haze;
	public final HeightMode heightMode;
	public final float height;
	public final float topY;
	public final float rainMultiplier;
	public final float dawnMultiplier;
	public final float sunGlow;
	// time_curve, sorted by tick
	private final int[] curveTimes;
	private final float[] curveValues;

	private FogProfile(String name, JsonObject json) {
		this.name = name;
		// a misspelt field would otherwise fall back to its default without a word
		for (Map.Entry<String, JsonElement> field : json.entrySet()) {
			// IMC profiles carry a name, and players copy them into the profiles folder as they are
			if (!FIELDS.contains(field.getKey()) && !field.getKey().equals("name")) {
				throw new IllegalArgumentException("unknown field \"" + field.getKey() + "\"; the fields are " + String.join(", ", FIELDS));
			}
		}
		enabled = getBoolean(json, "enabled", true);

		List<ResourceLocation> ids = new ArrayList<>();
		List<String> types = new ArrayList<>();
		boolean all = false;
		for (String entry : getStrings(json, "biomes", "a list of text like [\"minecraft:plains\", \"type:SWAMP\"]")) {
			if (entry.equals("*")) {
				all = true;
			} else if (entry.startsWith("type:")) {
				types.add(entry.substring(5).toUpperCase(Locale.ROOT));
			} else {
				ids.add(new ResourceLocation(entry));
			}
		}
		biomeIds = Collections.unmodifiableList(ids);
		biomeTypes = Collections.unmodifiableList(types);
		allBiomes = all;

		List<Integer> dims = new ArrayList<>();
		for (JsonElement element : getArray(json, "dimensions", "a list of numbers like [0, -1]")) {
			if (!isNumber(element)) throw wrongType("dimensions", "a list of numbers like [0, -1]", element);
			dims.add(element.getAsInt());
		}
		dimensions = Collections.unmodifiableList(dims);
		stages = Collections.unmodifiableList(getStrings(json, "stages", "a list of stage names like [\"act_two\"]"));
		notStages = Collections.unmodifiableList(getStrings(json, "not_stages", "a list of stage names like [\"act_two\"]"));

		color = parseColor("color", getString(json, "color", "#A8A8B0"));
		nightColor = json.has("night_color") ? parseColor("night_color", getString(json, "night_color", null))
				: new float[]{color[0] * 0.15f, color[1] * 0.15f, color[2] * 0.15f};
		density = MathHelper.clamp(getFloat(json, "density", 0.1f), 0f, MAX_DENSITY);
		haze = MathHelper.clamp(getFloat(json, "haze", 0.35f), 0f, 1f);
		String mode = getString(json, "height_mode", "fixed");
		switch (mode) {
			case "fixed":
				heightMode = HeightMode.FIXED;
				break;
			case "canopy":
				heightMode = HeightMode.CANOPY;
				break;
			case "absolute":
				heightMode = HeightMode.ABSOLUTE;
				break;
			case "cave":
				heightMode = HeightMode.CAVE;
				break;
			default:
				throw new IllegalArgumentException(
						"height_mode must be \"fixed\", \"canopy\", \"absolute\" or \"cave\", not \"" + mode + "\"");
		}
		height = MathHelper.clamp(getFloat(json, "height", 12f), 1f, 64f);
		if (heightMode == HeightMode.ABSOLUTE && !json.has("top_y")) {
			throw new IllegalArgumentException("height_mode \"absolute\" needs a \"top_y\"");
		}
		topY = MathHelper.clamp(getFloat(json, "top_y", 64f), 1f, MAX_HEIGHT);
		rainMultiplier = Math.max(0f, getFloat(json, "rain_multiplier", 1f));
		dawnMultiplier = Math.max(0f, getFloat(json, "dawn_multiplier", 1f));
		sunGlow = MathHelper.clamp(getFloat(json, "sun_glow", 0.4f), 0f, MAX_SUN_GLOW);

		TreeMap<Integer, Float> curve = new TreeMap<>();
		if (json.has("time_curve")) {
			JsonElement points = json.get("time_curve");
			if (!points.isJsonObject()) throw wrongType("time_curve", "an object like {\"18000\": 1}", points);
			for (Map.Entry<String, JsonElement> point : points.getAsJsonObject().entrySet()) {
				int time;
				try {
					time = Integer.parseInt(point.getKey().trim());
				} catch (NumberFormatException e) {
					throw new IllegalArgumentException("time_curve times must be ticks like \"18000\", not \"" + point.getKey() + "\"");
				}
				int tick = Math.floorMod(time, DAY_TICKS);
				if (!isNumber(point.getValue()))
					throw wrongType("time_curve", "ticks mapped to numbers like {\"18000\": 1}", point.getValue());
				if (curve.put(tick, Math.max(0f, point.getValue().getAsFloat())) != null) {
					throw new IllegalArgumentException("time_curve has two points at the same time of day: \"" + point.getKey() + "\" is tick " + tick);
				}
			}
		}
		curveTimes = new int[curve.size()];
		curveValues = new float[curve.size()];
		int n = 0;
		for (Map.Entry<Integer, Float> point : curve.entrySet()) {
			curveTimes[n] = point.getKey();
			curveValues[n++] = point.getValue();
		}
	}

	// Turns Gson's exceptions into an IllegalArgumentException with something readable for the log
	public static FogProfile parse(String name, JsonObject json) {
		try {
			return new FogProfile(name, json);
		} catch (IllegalArgumentException e) {
			throw e;
		} catch (RuntimeException e) {
			throw new IllegalArgumentException(e.getMessage() == null ? e.toString() : e.getMessage(), e);
		}
	}

	static float[] parseColor(String key, String text) {
		String hex = text.startsWith("#") ? text.substring(1) : text;
		if (!hex.matches("[0-9a-fA-F]{6}"))
			throw new IllegalArgumentException("\"" + key + "\" must be a colour like \"#RRGGBB\", not \"" + text + "\"");
		int rgb = Integer.parseInt(hex, 16);
		return new float[]{((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f};
	}

	// Gson's own errors name neither the field nor the value
	private static IllegalArgumentException wrongType(String key, String expected, JsonElement found) {
		return new IllegalArgumentException("\"" + key + "\" must be " + expected + ", not " + found);
	}

	private static boolean isNumber(JsonElement element) {
		return element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
	}

	private static boolean getBoolean(JsonObject json, String key, boolean fallback) {
		if (!json.has(key)) return fallback;
		JsonElement element = json.get(key);
		if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean())
			throw wrongType(key, "true or false", element);
		return element.getAsBoolean();
	}

	private static float getFloat(JsonObject json, String key, float fallback) {
		if (!json.has(key)) return fallback;
		JsonElement element = json.get(key);
		if (!isNumber(element)) throw wrongType(key, "a number", element);
		return element.getAsFloat();
	}

	private static String getString(JsonObject json, String key, String fallback) {
		if (!json.has(key)) return fallback;
		JsonElement element = json.get(key);
		if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
			throw wrongType(key, "text in quotes", element);
		return element.getAsString();
	}

	private static JsonArray getArray(JsonObject json, String key, String expected) {
		if (!json.has(key)) return new JsonArray();
		JsonElement element = json.get(key);
		if (!element.isJsonArray()) throw wrongType(key, expected, element);
		return element.getAsJsonArray();
	}

	private static List<String> getStrings(JsonObject json, String key, String expected) {
		List<String> list = new ArrayList<>();
		for (JsonElement element : getArray(json, key, expected)) {
			if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
				throw wrongType(key, expected, element);
			list.add(element.getAsString());
		}
		return list;
	}

	// Eases between points, wrapping from the last one of the day round to the first
	public float timeMultiplier(long timeOfDay) {
		int count = curveTimes.length;
		if (count == 0) return 1f;
		if (count == 1) return curveValues[0];
		int t = (int) Math.floorMod(timeOfDay, (long) DAY_TICKS);
		int next = 0;
		while (next < count && curveTimes[next] <= t) next++;
		int prev = (next + count - 1) % count;
		next %= count;
		int span = Math.floorMod(curveTimes[next] - curveTimes[prev], DAY_TICKS);
		float f = (float) Math.floorMod(t - curveTimes[prev], DAY_TICKS) / span;
		f = f * f * (3f - 2f * f);
		return curveValues[prev] + (curveValues[next] - curveValues[prev]) * f;
	}

	public boolean appliesIn(int dimension) {
		return dimensions.isEmpty() || dimensions.contains(dimension);
	}

	public boolean usesStages() {
		return !stages.isEmpty() || !notStages.isEmpty();
	}

	public boolean allowedByStages(Predicate<String> hasStage) {
		return (stages.isEmpty() || stages.stream().anyMatch(hasStage)) && notStages.stream().noneMatch(hasStage);
	}

	public enum HeightMode {
		FIXED,
		CANOPY,
		ABSOLUTE,
		CAVE
	}
}
