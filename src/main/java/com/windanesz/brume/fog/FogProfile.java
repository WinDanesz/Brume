package com.windanesz.brume.fog;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.DamageSource;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.common.BiomeDictionary;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.*;
import java.util.function.Predicate;

public final class FogProfile {

	// Both go into 8-bit textures as a fraction of these
	public static final float MAX_DENSITY = 0.5f;
	public static final float MAX_SUN_GLOW = 2f;
	// heights get 10 bits in a packed fog grid column; Expanded World Height goes up to 512
	public static final int MAX_HEIGHT = 1024;
	public static final int DAY_TICKS = 24000;
	// a fog day runs noon to noon, so an evening's fog and the next morning's roll together
	private static final int FOG_DAY_START = 6000;
	private static final int FOG_DAY_FADE = 1000;
	// Serene Seasons' twelve sub-seasons, 100 units each
	public static final int SEASON_CYCLE = 1200;
	private static final String[] SEASONS = {"spring", "summer", "autumn", "winter"};
	private static final String[] PHASES = {"early_", "mid_", "late_"};
	private static final String[] TROPICAL = {"early_dry", "mid_dry", "late_dry", "early_wet", "mid_wet", "late_wet"};
	// where in the cycle each season name peaks
	private static final Map<String, Integer> SEASON_POINTS = new LinkedHashMap<>();

	static {
		for (int s = 0; s < 4; s++) SEASON_POINTS.put(SEASONS[s], s * 300 + 150);
		for (int i = 0; i < 12; i++) SEASON_POINTS.put(PHASES[i % 3] + SEASONS[i / 3], i * 100 + 50);
		SEASON_POINTS.put("dry", 600);
		SEASON_POINTS.put("wet", 0);
		// each tropical season spans two sub-seasons, so they peak on the boundaries; mid_wet straddles the new year
		for (int t = 0; t < 6; t++) SEASON_POINTS.put(TROPICAL[t], (2 * t + 4) % 12 * 100);
	}

	// Hyxcate's lunar and solar events
	public static final List<String> EVENTS = Collections.unmodifiableList(Arrays.asList("full_moon", "blue_moon", "blood_moon",
			"star_shower", "red_giant", "grim_eclipse"));

	private static final List<String> FIELDS = Arrays.asList("enabled", "priority", "biomes", "dimensions", "color", "night_color",
			"density", "haze", "height_mode", "height", "top_y", "bottom_y", "rain_multiplier", "dawn_multiplier", "sun_glow", "chance", "wind", "rain_wind", "thunder_multiplier", "time_curve", "stages", "not_stages", "seasons", "season_multiplier", "events", "event_multiplier", "effects", "damage", "affects_mobs");
	public final String name;
	public final boolean enabled;
	public final int priority;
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
	public final List<String> seasons;
	public final List<String> events;
	public final float[] color;
	public final float[] nightColor;
	public final float density;
	public final float haze;
	public final HeightMode heightMode;
	public final float height;
	public final float topY;
	// 0: the mist starts at the ground
	public final float bottomY;
	public final float rainMultiplier;
	public final float dawnMultiplier;
	public final float sunGlow;
	public final float chance;
	public final float wind;
	public final float rainWind;
	public final float thunderMultiplier;
	// time_curve, sorted by tick
	private final int[] curveTimes;
	private final float[] curveValues;
	private final int[] seasonTimes;
	private final float[] seasonValues;
	private final Map<String, Float> eventMultipliers;
	// potion ID to amplifier, 0 being level I
	public final Map<ResourceLocation, Integer> effects;
	@Nullable
	public final Damage damage;
	public final boolean affectsMobs;

	private FogProfile(String name, JsonObject json, boolean strict) {
		this.name = name;
		// a misspelt field would otherwise fall back to its default without a word
		for (Map.Entry<String, JsonElement> field : json.entrySet()) {
			// IMC profiles carry a name, and players copy them into the profiles folder as they are
			if (strict && !FIELDS.contains(field.getKey()) && !field.getKey().equals("name")) {
				throw new IllegalArgumentException("unknown field \"" + field.getKey() + "\"; the fields are " + String.join(", ", FIELDS));
			}
		}
		enabled = getBoolean(json, "enabled", true);
		if (json.has("priority")) {
			JsonElement element = json.get("priority");
			if (!isNumber(element) || element.getAsFloat() != element.getAsInt()) throw wrongType("priority", "a whole number", element);
			priority = element.getAsInt();
		} else {
			priority = 0;
		}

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
		List<String> seasonList = new ArrayList<>();
		for (String season : getStrings(json, "seasons", "a list of seasons like [\"autumn\", \"wet\"]")) {
			seasonList.add(checkSeason("seasons", season));
		}
		seasons = Collections.unmodifiableList(seasonList);
		List<String> eventList = new ArrayList<>();
		for (String event : getStrings(json, "events", "a list of events like [\"blood_moon\"]")) {
			eventList.add(checkEvent("events", event));
		}
		events = Collections.unmodifiableList(eventList);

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
		if (json.has("bottom_y") && heightMode != HeightMode.ABSOLUTE) {
			throw new IllegalArgumentException("\"bottom_y\" only goes with height_mode \"absolute\"");
		}
		bottomY = MathHelper.clamp(getFloat(json, "bottom_y", 0f), 0f, MAX_HEIGHT);
		if (bottomY >= topY) {
			throw new IllegalArgumentException("\"bottom_y\" must be below \"top_y\", not " + json.get("bottom_y") + " with a top_y of " + json.get("top_y"));
		}
		rainMultiplier = Math.max(0f, getFloat(json, "rain_multiplier", 1f));
		dawnMultiplier = Math.max(0f, getFloat(json, "dawn_multiplier", 1f));
		sunGlow = MathHelper.clamp(getFloat(json, "sun_glow", 0.4f), 0f, MAX_SUN_GLOW);
		chance = MathHelper.clamp(getFloat(json, "chance", 1f), 0f, 1f);
		wind = MathHelper.clamp(getFloat(json, "wind", 0f), 0f, 1f);
		rainWind = MathHelper.clamp(getFloat(json, "rain_wind", wind), 0f, 1f);
		thunderMultiplier = Math.max(0f, getFloat(json, "thunder_multiplier", 1f));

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

		TreeMap<Integer, Float> seasonCurve = new TreeMap<>();
		if (json.has("season_multiplier")) {
			JsonElement points = json.get("season_multiplier");
			if (!points.isJsonObject()) throw wrongType("season_multiplier", "an object like {\"autumn\": 1.5}", points);
			boolean temperate = false, tropical = false;
			Set<String> named = new HashSet<>();
			for (Map.Entry<String, JsonElement> point : points.getAsJsonObject().entrySet()) {
				String season = checkSeason("season_multiplier", point.getKey());
				if (!isNumber(point.getValue()))
					throw wrongType("season_multiplier", "seasons mapped to numbers like {\"autumn\": 1.5}", point.getValue());
				String whole = wholeSeason(season);
				if (whole.equals("wet") || whole.equals("dry")) tropical = true;
				else temperate = true;
				named.add(whole);
				if (seasonCurve.put(SEASON_POINTS.get(season), Math.max(0f, point.getValue().getAsFloat())) != null) {
					throw new IllegalArgumentException("season_multiplier names the same point twice, at \"" + point.getKey() + "\": a season peaks in its mid part");
				}
			}
			if (temperate && tropical) {
				throw new IllegalArgumentException("season_multiplier can't mix wet and dry with spring, summer, autumn and winter; give tropical biomes their own profile");
			}
			// a season left out stays at 1
			for (String whole : tropical ? new String[]{"dry", "wet"} : SEASONS) {
				if (!named.contains(whole)) seasonCurve.put(SEASON_POINTS.get(whole), 1f);
			}
		}
		seasonTimes = new int[seasonCurve.size()];
		seasonValues = new float[seasonCurve.size()];
		n = 0;
		for (Map.Entry<Integer, Float> point : seasonCurve.entrySet()) {
			seasonTimes[n] = point.getKey();
			seasonValues[n++] = point.getValue();
		}

		Map<String, Float> eventMap = new LinkedHashMap<>();
		if (json.has("event_multiplier")) {
			JsonElement points = json.get("event_multiplier");
			if (!points.isJsonObject()) throw wrongType("event_multiplier", "an object like {\"blood_moon\": 2}", points);
			for (Map.Entry<String, JsonElement> point : points.getAsJsonObject().entrySet()) {
				String event = checkEvent("event_multiplier", point.getKey());
				if (!isNumber(point.getValue()))
					throw wrongType("event_multiplier", "events mapped to numbers like {\"blood_moon\": 2}", point.getValue());
				if (eventMap.put(event, Math.max(0f, point.getValue().getAsFloat())) != null) {
					throw new IllegalArgumentException("event_multiplier names \"" + event + "\" twice");
				}
			}
		}
		eventMultipliers = Collections.unmodifiableMap(eventMap);

		Map<ResourceLocation, Integer> effectMap = new LinkedHashMap<>();
		if (json.has("effects")) {
			JsonElement list = json.get("effects");
			String expected = "potions mapped to levels like {\"minecraft:slowness\": 0}, where 0 is level I";
			if (!list.isJsonObject()) throw wrongType("effects", expected, list);
			for (Map.Entry<String, JsonElement> effect : list.getAsJsonObject().entrySet()) {
				JsonElement level = effect.getValue();
				if (!isNumber(level) || level.getAsFloat() != level.getAsInt() || level.getAsInt() < 0 || level.getAsInt() > 255) {
					throw new IllegalArgumentException("\"effects\" levels must be whole numbers from 0 (level I) to 255, not " + level + " for \"" + effect.getKey() + "\"");
				}
				effectMap.put(new ResourceLocation(effect.getKey()), level.getAsInt());
			}
		}
		effects = Collections.unmodifiableMap(effectMap);
		damage = json.has("damage") ? new Damage(json.get("damage"), strict) : null;
		affectsMobs = getBoolean(json, "affects_mobs", false);
	}

	private static String checkSeason(String key, String season) {
		String name = season.toLowerCase(Locale.ROOT);
		if (!SEASON_POINTS.containsKey(name)) {
			throw new IllegalArgumentException("\"" + key + "\" has an unknown season \"" + season + "\"; the seasons are " + String.join(", ", SEASON_POINTS.keySet()));
		}
		return name;
	}

	private static String checkEvent(String key, String event) {
		String name = event.toLowerCase(Locale.ROOT);
		if (!EVENTS.contains(name)) {
			throw new IllegalArgumentException("\"" + key + "\" has an unknown event \"" + event + "\"; the events are " + String.join(", ", EVENTS));
		}
		return name;
	}

	// "mid_autumn" -> "autumn", "early_wet" -> "wet"
	private static String wholeSeason(String season) {
		return season.substring(season.lastIndexOf('_') + 1);
	}

	// Every name that holds at this point of the cycle, from 0 (the start of early spring) to 1
	public static Set<String> seasonNamesAt(float position) {
		int sub = Math.floorMod((int) Math.floor(position * 12), 12);
		// Serene Seasons' own formula
		int tropical = ((sub + 11) / 2 + 5) % 6;
		Set<String> names = new HashSet<>();
		names.add(SEASONS[sub / 3]);
		names.add(PHASES[sub % 3] + SEASONS[sub / 3]);
		names.add(TROPICAL[tropical]);
		names.add(tropical < 3 ? "dry" : "wet");
		return names;
	}

	public static FogProfile parse(String name, JsonObject json) {
		return parse(name, json, true);
	}

	// A server on a newer Brume may send fields this version doesn't know, so its profiles skip them instead
	public static FogProfile parseFromServer(String name, JsonObject json) {
		return parse(name, json, false);
	}

	// Turns Gson's exceptions into an IllegalArgumentException with something readable for the log
	private static FogProfile parse(String name, JsonObject json, boolean strict) {
		try {
			return new FogProfile(name, json, strict);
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

	public float timeMultiplier(long timeOfDay) {
		return ease(curveTimes, curveValues, DAY_TICKS, Math.floorMod(timeOfDay, (long) DAY_TICKS));
	}

	// position as for seasonNamesAt; below 0 when there are no seasons here
	public float seasonMultiplier(float position) {
		if (position < 0f) return 1f;
		return ease(seasonTimes, seasonValues, SEASON_CYCLE, position * SEASON_CYCLE);
	}

	// weights holds each running event, from 0 as it fades in to 1
	public float eventMultiplier(Map<String, Float> weights) {
		float m = 1f;
		for (Map.Entry<String, Float> event : eventMultipliers.entrySet()) {
			Float weight = weights.get(event.getKey());
			if (weight != null) m *= 1f + (event.getValue() - 1f) * weight;
		}
		return m;
	}

	// A profile that waits for events fades in and out with them
	public float eventPresence(Map<String, Float> weights) {
		if (events.isEmpty()) return 1f;
		float presence = 0f;
		for (String event : events) {
			Float weight = weights.get(event);
			if (weight != null) presence = Math.max(presence, weight);
		}
		return presence;
	}

	// Eases between points, wrapping from the last one round to the first
	private static float ease(int[] times, float[] values, int period, float t) {
		int count = times.length;
		if (count == 0) return 1f;
		if (count == 1) return values[0];
		t = (t % period + period) % period;
		int next = 0;
		while (next < count && times[next] <= t) next++;
		int prev = (next + count - 1) % count;
		next %= count;
		int span = Math.floorMod(times[next] - times[prev], period);
		float f = ((t - times[prev]) % period + period) % period / span;
		f = f * f * (3f - 2f * f);
		return values[prev] + (values[next] - values[prev]) * f;
	}

	// Before rain, which only falls in some biomes. Cave fog only follows the chance.
	public float dryDensity(long timeOfDay, boolean sky, float seasonPosition, Map<String, Float> events) {
		if (heightMode == HeightMode.CAVE) return density * eventPresence(events) * dayFactor(timeOfDay);
		float d = density;
		if (sky) {
			// sunrise is at 23500
			long fromSunrise = Math.abs(Math.floorMod(timeOfDay, (long) DAY_TICKS) - 23500L);
			fromSunrise = Math.min(fromSunrise, DAY_TICKS - fromSunrise);
			float f = MathHelper.clamp(fromSunrise / 1500f, 0f, 1f);
			float dawn = 1f - f * f * (3f - 2f * f);
			d *= (1f + (dawnMultiplier - 1f) * dawn) * timeMultiplier(timeOfDay);
		}
		return d * seasonMultiplier(seasonPosition) * eventMultiplier(events) * eventPresence(events) * dayFactor(timeOfDay);
	}

	public static long fogDay(long timeOfDay) {
		return Math.floorDiv(timeOfDay - FOG_DAY_START, DAY_TICKS);
	}

	// Rolled from the day and the name alone, so the server and every client agree without a word between them
	public boolean comesOutOn(long day) {
		if (chance >= 1f) return true;
		long z = name.hashCode() + day * 0x9E3779B97F4A7C15L;
		// SplitMix64's finaliser
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		z ^= z >>> 31;
		return (z >>> 40) / (float) (1 << 24) < chance;
	}

	// 1 on a day the fog comes out, 0 on one it doesn't, eased across the noon between them
	public float dayFactor(long timeOfDay) {
		if (chance >= 1f) return 1f;
		long day = fogDay(timeOfDay);
		float today = comesOutOn(day) ? 1f : 0f;
		long into = Math.floorMod(timeOfDay - FOG_DAY_START, (long) DAY_TICKS);
		if (into >= FOG_DAY_FADE) return today;
		float yesterday = comesOutOn(day - 1) ? 1f : 0f;
		float f = into / (float) FOG_DAY_FADE;
		f = f * f * (3f - 2f * f);
		return yesterday + (today - yesterday) * f;
	}

	public float rainFactor(float rain) {
		return heightMode == HeightMode.CAVE ? 1f : 1f + (rainMultiplier - 1f) * rain;
	}

	public float stormFactor(float rain, float thunder) {
		return heightMode == HeightMode.CAVE ? 1f : rainFactor(rain) * (1f + (thunderMultiplier - 1f) * thunder);
	}

	public float windIn(float rain) {
		return wind + (rainWind - wind) * rain;
	}

	public static Map<Biome, int[]> matchBiomes(List<FogProfile> profiles) {
		Map<Biome, int[]> map = new IdentityHashMap<>();
		for (Biome biome : ForgeRegistries.BIOMES) {
			ResourceLocation id = biome.getRegistryName();
			Set<String> types = new HashSet<>();
			for (BiomeDictionary.Type type : BiomeDictionary.getTypes(biome)) types.add(type.getName());
			int[] level = new int[profiles.size()];
			List<Integer> matches = new ArrayList<>();
			for (int i = 0; i < profiles.size(); i++) {
				FogProfile profile = profiles.get(i);
				if (profile.biomeIds.contains(id)) level[i] = 0;
				else if (!Collections.disjoint(types, profile.biomeTypes)) level[i] = 1;
				else if (profile.allBiomes) level[i] = 2;
				else continue;
				matches.add(i);
			}
			sortMatches(profiles, matches, level);
			if (!matches.isEmpty()) map.put(biome, matches.stream().mapToInt(Integer::intValue).toArray());
		}
		return map;
	}

	// The highest "priority" wins. Then an ID match (level 0) beats a type match (1), which beats "*" (2). Among equal
	// matches a profile that only shows during events comes first, so it takes over while one runs; then an everyday
	// profile beats one with a chance, so an occasional fog can't keep a biome's own mist away. Other ties go to the
	// first in the list.
	static void sortMatches(List<FogProfile> profiles, List<Integer> matches, int[] level) {
		matches.sort(Comparator.comparingInt((Integer i) -> profiles.get(i).priority).reversed()
				.thenComparingInt(i -> level[i])
				.thenComparing(i -> profiles.get(i).events.isEmpty())
				.thenComparing(i -> profiles.get(i).chance < 1f));
	}

	public boolean appliesIn(int dimension) {
		return dimensions.isEmpty() || dimensions.contains(dimension);
	}

	public boolean usesStages() {
		return !stages.isEmpty() || !notStages.isEmpty();
	}

	public boolean usesSeasons() {
		return !seasons.isEmpty() || seasonTimes.length > 0;
	}

	// null when there are no seasons here, and then the profile shows as if it had no "seasons"
	public boolean allowedBySeason(@Nullable Set<String> now) {
		return seasons.isEmpty() || now == null || !Collections.disjoint(seasons, now);
	}

	public boolean usesEvents() {
		return !events.isEmpty() || !eventMultipliers.isEmpty();
	}

	// Unlike seasons, no events at all (or no Hyxcate) keeps an event profile hidden
	public boolean allowedByEvent(Set<String> running) {
		return events.isEmpty() || !Collections.disjoint(events, running);
	}

	public boolean allowedByStages(Predicate<String> hasStage) {
		return (stages.isEmpty() || stages.stream().anyMatch(hasStage)) && notStages.stream().noneMatch(hasStage);
	}

	// Dealt once a second to players in the mist
	public static final class Damage {

		public static final String DEFAULT_TYPE = "brume_fog";
		private static final List<String> FIELDS = Arrays.asList("amount", "type", "bypasses_armor", "fire", "magic", "absolute", "death_message");
		private static final Map<String, DamageSource> VANILLA = new LinkedHashMap<>();

		static {
			for (DamageSource source : new DamageSource[]{DamageSource.IN_FIRE, DamageSource.LIGHTNING_BOLT, DamageSource.ON_FIRE,
					DamageSource.LAVA, DamageSource.HOT_FLOOR, DamageSource.IN_WALL, DamageSource.CRAMMING, DamageSource.DROWN,
					DamageSource.STARVE, DamageSource.CACTUS, DamageSource.FALL, DamageSource.FLY_INTO_WALL, DamageSource.OUT_OF_WORLD,
					DamageSource.GENERIC, DamageSource.MAGIC, DamageSource.WITHER, DamageSource.ANVIL, DamageSource.FALLING_BLOCK,
					DamageSource.DRAGON_BREATH, DamageSource.FIREWORKS}) {
				VANILLA.put(source.getDamageType(), source);
			}
		}

		public final float amount;
		public final DamageSource source;

		private Damage(JsonElement element, boolean strict) {
			if (!element.isJsonObject()) throw wrongType("damage", "an object like {\"amount\": 1, \"type\": \"wither\"}", element);
			JsonObject json = element.getAsJsonObject();
			for (Map.Entry<String, JsonElement> field : json.entrySet()) {
				if (strict && !FIELDS.contains(field.getKey())) {
					throw new IllegalArgumentException("\"damage\" has an unknown field \"" + field.getKey() + "\"; its fields are " + String.join(", ", FIELDS));
				}
			}
			if (!json.has("amount")) throw new IllegalArgumentException("\"damage\" needs an \"amount\", in half-hearts a second");
			amount = getFloat(json, "amount", 0f);
			if (amount <= 0f) throw new IllegalArgumentException("\"damage\" \"amount\" must be above 0, not " + json.get("amount"));
			String type = getString(json, "type", DEFAULT_TYPE);
			boolean bypassesArmor = getBoolean(json, "bypasses_armor", false);
			boolean fire = getBoolean(json, "fire", false);
			boolean magic = getBoolean(json, "magic", false);
			boolean absolute = getBoolean(json, "absolute", false);
			String deathMessage = getString(json, "death_message", null);

			DamageSource vanilla = VANILLA.get(type);
			if (vanilla != null) {
				// vanilla checks some of these by identity, so a copy wouldn't do
				if (bypassesArmor || fire || magic || absolute || deathMessage != null) {
					throw new IllegalArgumentException("\"damage\" type \"" + type + "\" is vanilla's and keeps its own behaviour and death message; "
							+ "bypasses_armor, fire, magic, absolute and death_message only go with a type of your own");
				}
				source = vanilla;
			} else {
				source = new FogDamageSource(type, deathMessage);
				if (bypassesArmor) source.setDamageBypassesArmor();
				if (fire) source.setFireDamage();
				if (magic) source.setMagicDamage();
				if (absolute) source.setDamageIsAbsolute();
			}
		}
	}

	private static final class FogDamageSource extends DamageSource {

		@Nullable
		private final String deathMessage;

		FogDamageSource(String type, @Nullable String deathMessage) {
			super(type);
			this.deathMessage = deathMessage;
		}

		// a translation key falls back to the text itself, so this takes either
		@Override
		public ITextComponent getDeathMessage(EntityLivingBase entity) {
			if (deathMessage == null) return super.getDeathMessage(entity);
			return new TextComponentTranslation(deathMessage, entity.getDisplayName());
		}
	}

	public enum HeightMode {
		FIXED,
		CANOPY,
		ABSOLUTE,
		CAVE
	}
}
