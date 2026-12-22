package com.windanesz.brume.client;

import com.windanesz.brume.Settings;
import com.windanesz.brume.fog.FogEffects;
import com.windanesz.brume.fog.FogProfile;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.BiomeDictionary;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

// The cave grid samples biomes at the camera's height, since that's where cave biome mods
// (Biomes Below API) report them.
final class FogGrid {

	static final int COLUMN = 4;
	static final float MAX_THINNING = 0.25f;
	static final int MAX_HEIGHT = FogProfile.MAX_HEIGHT;
	private static final int PROFILE_MASK = (1 << 9) - 1;
	// one short of the mask, so a column with every bit set can never read as -1
	static final int MAX_PROFILES = PROFILE_MASK - 1;
	// below this the shader skips a cell, so the slab bounds skip it too
	static final float MIN_DENSITY = 0.004f;
	// so the blur doesn't fade the mist out before the fog distance
	private static final int MARGIN = 3;
	private static final int REFRESH_TICKS = 20;
	private static final float THINNING = 0.11f;
	private static final int FLOOR_SEARCH = 48;
	private static final int CAVE_AIR_SEARCH = 12;
	private static final int CAVE_FLOOR_SEARCH = 24;
	private static final int CAVE_LAYER = 4;
	// so pitch-black caves still show a faint haze
	private static final float CAVE_AMBIENT = 0.1f;
	private static final int SEA = 1 << 31;
	private static final int DRY = 1 << 30;
	private static final int COVERED = 1 << 29;
	private static final int ROOF_DEPTH = 3;
	// columns without fog still blur into their neighbours' ceilings
	private static final float EMPTY_HEIGHT = 10f;
	private final boolean caves;
	int originX = Integer.MIN_VALUE, originZ = Integer.MIN_VALUE;
	boolean anyFog, anySea;
	float slabMinY, slabMaxY;
	int gridTex = -1, colorTex = -1, styleTex = -1;
	int size;
	// bit 31: open sea at sea level, 30: no rain or snow falls here, 29: the floor is a roof with air under it, 20-28: profile index + 1 (0 = no fog), 10-19: top, 0-9: floor (0 = solid rock in caves). -1 = not looked up
	private Long2IntOpenHashMap columns = new Long2IntOpenHashMap();
	// cave columns from the previous height, shown until the new lookups catch up
	private Long2IntOpenHashMap staleColumns = new Long2IntOpenHashMap();
	private int sampleY = Integer.MIN_VALUE;
	private boolean hasProfiles;
	private World world;
	// one past the highest block
	private int worldTop = 256;
	private int generation = -1;
	private List<FogProfile> profiles;
	private boolean lookupsPending = true;
	private long lastRefreshTick;
	private float nightVision, gamma;
	private int lookupBudget;
	private float[] mask, density, haze, red, green, blue, floorY, roofY, topY, ceilY, bottomY, thinning, glow, wind, sea, light, scratchLight, scratch;
	private boolean[] canopy, absolute, dry, covered, knownFloor, scratchKnown;
	private int[] profileIndex, packedColumn, lookupOrder;
	private ByteBuffer gridPixels, colorPixels, stylePixels;
	private float[] profileDensity = new float[0], profileDryDensity = new float[0], profileWind = new float[0];
	private float[][] profileColor = new float[0][];

	FogGrid(boolean caves) {
		this.caves = caves;
		columns.defaultReturnValue(-1);
		staleColumns.defaultReturnValue(-1);
	}

	static int pack(int profile, int top, int floor, boolean dry, boolean covered) {
		return (dry ? DRY : 0) | (covered ? COVERED : 0) | (profile << 20) | (top << 10) | floor;
	}

	static int profileOf(int packed) {
		return (packed >>> 20) & PROFILE_MASK;
	}

	static int topOf(int packed) {
		return (packed >>> 10) & (MAX_HEIGHT - 1);
	}

	static int floorOf(int packed) {
		return packed & (MAX_HEIGHT - 1);
	}

	static long key(int cx, int cz) {
		return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
	}

	static void evictOutside(Long2IntOpenHashMap columns, int originX, int originZ, int size) {
		for (LongIterator it = columns.keySet().iterator(); it.hasNext(); ) {
			long key = it.nextLong();
			int cx = (int) (key >> 32), cz = (int) key;
			if (cx < originX || cx >= originX + size || cz < originZ || cz >= originZ + size) it.remove();
		}
	}

	// The origin is Integer.MIN_VALUE until the first update, so stay in column units: multiplying it overflows
	static boolean coversGridColumn(int minX, int minZ, int maxX, int maxZ, int originX, int originZ, int size) {
		return coversColumnCentre(minX, maxX, originX, size) && coversColumnCentre(minZ, maxZ, originZ, size);
	}

	private static boolean coversColumnCentre(int min, int max, int origin, int size) {
		int first = Math.floorDiv(min - COLUMN / 2 + COLUMN - 1, COLUMN);
		int last = Math.floorDiv(max - COLUMN / 2, COLUMN);
		return first <= last && last >= origin && first < origin + size;
	}

	// Every layer change looks up the whole cave grid again, so a jump or a step mustn't flip it: the eye has
	// to be a block past the current layer's edge
	static int caveLayer(int current, double eyeY, int worldTop) {
		int layer = MathHelper.clamp(Math.floorDiv(MathHelper.floor(eyeY), CAVE_LAYER) * CAVE_LAYER, 1, worldTop - 1);
		if (current == Integer.MIN_VALUE || eyeY < current - 1 || eyeY >= current + CAVE_LAYER + 1) return layer;
		return current;
	}

	// Grid cells sorted by distance from the player's column, which is always (size / 2, size / 2)
	static int[] nearestFirst(int size) {
		long[] byDistance = new long[size * size];
		for (int i = 0; i < byDistance.length; i++) {
			long dx = i % size - size / 2, dz = i / size - size / 2;
			byDistance[i] = (dx * dx + dz * dz) << 32 | i;
		}
		Arrays.sort(byDistance);
		int[] order = new int[byDistance.length];
		for (int i = 0; i < order.length; i++) order[i] = (int) byDistance[i];
		return order;
	}

	// The texture blends each floor toward the next column's, so a roof has to reach one column past itself
	// or the floor slopes down to the ground inside the room
	static void roofFloors(float[] floor, boolean[] covered, float[] out, int size) {
		for (int z = 0; z < size; z++) {
			for (int x = 0; x < size; x++) {
				float best = 0f;
				for (int dz = -1; dz <= 1; dz++) {
					for (int dx = -1; dx <= 1; dx++) {
						int nx = x + dx, nz = z + dz;
						if (nx < 0 || nz < 0 || nx >= size || nz >= size || !covered[nz * size + nx]) continue;
						best = Math.max(best, floor[nz * size + nx]);
					}
				}
				out[z * size + x] = best;
			}
		}
	}

	// The min filter pulls a floating band's floor down to the ground beside it, so lift it back. Fogless columns next to
	// the band take its floor and top too, or the blur drags its edges down; two passes of a 3x3 blur reach two columns.
	static void bandEdges(float[] bottom, int[] profile, float[] floor, float[] ceil, int size) {
		for (int z = 0; z < size; z++) {
			for (int x = 0; x < size; x++) {
				int i = z * size + x;
				if (profile[i] >= 0) {
					floor[i] = Math.max(floor[i], bottom[i]);
					continue;
				}
				int band = -1;
				for (int dz = -2; dz <= 2; dz++) {
					for (int dx = -2; dx <= 2; dx++) {
						int nx = x + dx, nz = z + dz;
						if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
						int j = nz * size + nx;
						if (bottom[j] > 0f && (band < 0 || bottom[j] > bottom[band])) band = j;
					}
				}
				if (band < 0) continue;
				floor[i] = Math.max(floor[i], bottom[band]);
				ceil[i] = Math.max(ceil[i], ceil[band]);
			}
		}
	}

	private static boolean isOpenBelow(World world, BlockPos.MutableBlockPos pos, int roofY) {
		for (int y = roofY - 1; y >= Math.max(0, roofY - ROOF_DEPTH); y--) {
			pos.setY(y);
			Material material = world.getBlockState(pos).getMaterial();
			if (!material.blocksMovement() && !material.isLiquid()) return true;
		}
		return false;
	}

	private static boolean isCaveAir(World world, BlockPos.MutableBlockPos pos, int y, int top) {
		if (y < 1 || y >= top) return false;
		pos.setY(y);
		Material material = world.getBlockState(pos).getMaterial();
		return !material.blocksMovement() && !material.isLiquid();
	}

	// the Brightness slider's curve from EntityRenderer.updateLightmap
	static float brighten(float brightness, float gamma) {
		float dark = 1f - brightness;
		return MathHelper.clamp(brightness * (1f - gamma) + (1f - dark * dark * dark * dark) * gamma, 0f, 1f);
	}

	private static byte toByte(float value) {
		return (byte) (int) (MathHelper.clamp(value, 0f, 1f) * 255f);
	}

	private static short toShort(float value) {
		return (short) (int) (MathHelper.clamp(value, 0f, 1f) * 65535f);
	}

	static float smoothstep(float edge0, float edge1, float v) {
		float t = MathHelper.clamp((v - edge0) / (edge1 - edge0), 0f, 1f);
		return t * t * (3f - 2f * t);
	}

	private void allocate(int size) {
		this.size = size;
		lookupBudget = size * 8;
		int n = size * size;
		mask = new float[n];
		density = new float[n];
		haze = new float[n];
		red = new float[n];
		green = new float[n];
		blue = new float[n];
		floorY = new float[n];
		roofY = new float[n];
		topY = new float[n];
		ceilY = new float[n];
		bottomY = new float[n];
		thinning = new float[n];
		glow = new float[n];
		wind = new float[n];
		sea = new float[n];
		light = new float[n];
		scratchLight = new float[n];
		scratch = new float[n];
		canopy = new boolean[n];
		dry = new boolean[n];
		covered = new boolean[n];
		absolute = new boolean[n];
		knownFloor = new boolean[n];
		scratchKnown = new boolean[n];
		profileIndex = new int[n];
		packedColumn = new int[n];
		lookupOrder = nearestFirst(size);
		gridPixels = BufferUtils.createByteBuffer(n * 4 * 2);
		colorPixels = BufferUtils.createByteBuffer(n * 4);
		stylePixels = BufferUtils.createByteBuffer(n * 4);
		for (int id : new int[]{gridTex, colorTex, styleTex}) {
			if (id != -1) GlStateManager.deleteTexture(id);
		}
		gridTex = colorTex = styleTex = -1;
		originX = originZ = Integer.MIN_VALUE;
		lookupsPending = true;
		anyFog = anySea = false;
	}

	void reset() {
		columns.clear();
		staleColumns.clear();
		sampleY = Integer.MIN_VALUE;
		world = null;
		originX = originZ = Integer.MIN_VALUE;
		lookupsPending = true;
		anyFog = anySea = false;
	}

	// Lookups only read each column's centre, so only a change there drops it. The next refresh looks it up again.
	void invalidate(int minX, int minZ, int maxX, int maxZ) {
		for (int cz = Math.floorDiv(minZ, COLUMN); cz <= Math.floorDiv(maxZ, COLUMN); cz++) {
			int z = cz * COLUMN + COLUMN / 2;
			if (z < minZ || z > maxZ) continue;
			for (int cx = Math.floorDiv(minX, COLUMN); cx <= Math.floorDiv(maxX, COLUMN); cx++) {
				int x = cx * COLUMN + COLUMN / 2;
				if (x < minX || x > maxX) continue;
				long key = key(cx, cz);
				columns.remove(key);
				staleColumns.remove(key);
			}
		}
	}

	// A newly arrived chunk's columns were never cached, so invalidating alone would leave them for the next refresh
	void invalidateAndLookUp(int minX, int minZ, int maxX, int maxZ) {
		invalidate(minX, minZ, maxX, maxZ);
		if (coversGridColumn(minX, minZ, maxX, maxZ, originX, originZ, size)) lookupsPending = true;
	}

	void update(World world, double feetX, double eyeY, double feetZ, float distance, float partialTicks, float nightVision, float gamma) {
		int wanted = (MathHelper.ceil(distance / COLUMN) + MARGIN) * 2;
		if (wanted != size) allocate(wanted);
		if (world != this.world || generation != FogProfiles.generation()) {
			reset();
			this.world = world;
			worldTop = MathHelper.clamp(world.getHeight(), 16, MAX_HEIGHT);
			generation = FogProfiles.generation();
			profiles = FogProfiles.all();
			hasProfiles = false;
			for (FogProfile p : profiles) hasProfiles |= (p.heightMode == FogProfile.HeightMode.CAVE) == caves;
		}
		// the waves don't need a fog profile
		boolean waves = !caves && world.provider.hasSkyLight() && Settings.generalSettings.sea_effects
				&& Settings.generalSettings.sea_waves > 0.0;
		if (!hasProfiles && !waves) {
			anyFog = anySea = false;
			return;
		}

		long tick = world.getTotalWorldTime();
		int newOriginX = MathHelper.floor(feetX / COLUMN) - size / 2;
		int newOriginZ = MathHelper.floor(feetZ / COLUMN) - size / 2;
		boolean moved = newOriginX != originX || newOriginZ != originZ;
		if (caves) {
			int newSampleY = caveLayer(sampleY, eyeY, worldTop);
			if (newSampleY != sampleY) {
				sampleY = newSampleY;
				Long2IntOpenHashMap swap = staleColumns;
				staleColumns = columns;
				columns = swap;
				columns.clear();
				moved = true;
			}
		}
		// Chunks past the render distance may never arrive, so don't retry them every frame
		boolean refresh = Math.abs(tick - lastRefreshTick) >= REFRESH_TICKS;
		boolean relit = nightVision != this.nightVision || gamma != this.gamma;
		if (!moved && !lookupsPending && !refresh && !relit) return;
		if (refresh) lastRefreshTick = tick;
		this.nightVision = nightVision;
		this.gamma = gamma;
		originX = newOriginX;
		originZ = newOriginZ;

		if (columns.size() > size * size * 4) evictOutside(columns, originX, originZ, size);

		lookupsPending = lookUpColumns(world);
		fillCells(world);
		if (caves) {
			// rock columns borrow their neighbours' floors, or the blur drags the mist into the walls
			fillUnknownFloors();
			for (int i = 0; i < size * size; i++) {
				ceilY[i] = floorY[i] + (profileIndex[i] < 0 ? EMPTY_HEIGHT : profiles.get(profileIndex[i]).height);
			}
		}
		applyConditions(world, partialTicks);
		for (int i = 0; i < size * size; i++) {
			if (profileIndex[i] < 0) continue;
			density[i] = (dry[i] ? profileDryDensity : profileDensity)[profileIndex[i]];
			wind[i] = dry[i] ? profiles.get(profileIndex[i]).wind : profileWind[profileIndex[i]];
			float[] c = profileColor[profileIndex[i]];
			// night vision lights everything fully, like the lightmap does
			float lit = light[i] + (1f - light[i]) * nightVision;
			red[i] = c[0] * lit;
			green[i] = c[1] * lit;
			blue[i] = c[2] * lit;
		}
		buildTextures();
	}

	// Nearest first, or the mist around the player waits for the far edge after every change of cave layer.
	// True if the budget ran out before every column was looked up.
	private boolean lookUpColumns(World world) {
		int dimension = world.provider.getDimension();
		int budget = lookupBudget;
		boolean pending = false;
		for (int i : lookupOrder) {
			int cx = originX + i % size, cz = originZ + i / size;
			long key = key(cx, cz);
			int packed = columns.get(key);
			if (packed == -1) {
				if (budget > 0) {
					int x = cx * COLUMN + COLUMN / 2, z = cz * COLUMN + COLUMN / 2;
					packed = caves ? lookUpCave(world, dimension, x, z) : lookUpColumn(world, dimension, x, z);
					// unloaded columns are cheap, so they don't use up the budget
					if (packed != -1) {
						columns.put(key, packed);
						budget--;
					}
				} else {
					pending = true;
				}
				if (packed == -1 && caves) packed = staleColumns.get(key);
			}
			packedColumn[i] = packed;
		}
		return pending;
	}

	private void fillCells(World world) {
		// the client never updates getSkylightSubtracted(), so work it out from the time of day
		int skySubtracted = caves ? world.calculateSkylightSubtracted(1f) : 0;
		for (int gz = 0; gz < size; gz++) {
			for (int gx = 0; gx < size; gx++) {
				int cx = originX + gx, cz = originZ + gz;
				int i = gz * size + gx;
				int packed = packedColumn[i];
				int profile = packed == -1 ? 0 : profileOf(packed);
				covered[i] = packed != -1 && (packed & COVERED) != 0;
				dry[i] = packed != -1 && (packed & DRY) != 0;
				sea[i] = packed != -1 && (packed & SEA) != 0 ? 1f : 0f;
				profileIndex[i] = profile - 1;
				floorY[i] = packed == -1 ? 63f : floorOf(packed);
				topY[i] = packed == -1 ? 63f : topOf(packed);
				knownFloor[i] = !caves || (packed != -1 && floorY[i] > 0f);
				light[i] = 1f;
				if (profile == 0) {
					mask[i] = density[i] = haze[i] = red[i] = green[i] = blue[i] = thinning[i] = glow[i] = wind[i] = 0f;
					canopy[i] = absolute[i] = false;
					bottomY[i] = 0f;
					ceilY[i] = floorY[i] + EMPTY_HEIGHT;
				} else {
					FogProfile p = profiles.get(profile - 1);
					mask[i] = 1f;
					haze[i] = p.haze;
					glow[i] = p.sunGlow / FogProfile.MAX_SUN_GLOW;
					wind[i] = p.wind;
					canopy[i] = p.heightMode == FogProfile.HeightMode.CANOPY;
					absolute[i] = p.heightMode == FogProfile.HeightMode.ABSOLUTE;
					bottomY[i] = p.heightMode == FogProfile.HeightMode.ABSOLUTE ? p.bottomY : 0f;
					if (caves) {
						glow[i] = 0f;
						thinning[i] = THINNING / MAX_THINNING;
						if (knownFloor[i])
							light[i] = caveLight(world, cx * COLUMN + COLUMN / 2, (int) floorY[i] + 1, cz * COLUMN + COLUMN / 2, skySubtracted, gamma);
					} else if (p.heightMode == FogProfile.HeightMode.ABSOLUTE) {
						ceilY[i] = p.topY;
						thinning[i] = 0f;
					} else {
						ceilY[i] = floorY[i] + p.height;
						thinning[i] = THINNING / MAX_THINNING;
					}
				}
			}
		}
	}

	private void applyConditions(World world, float partialTicks) {
		if (profileDensity.length != profiles.size()) {
			profileDensity = new float[profiles.size()];
			profileDryDensity = new float[profiles.size()];
			profileWind = new float[profiles.size()];
			profileColor = new float[profiles.size()][3];
		}
		boolean sky = world.provider.hasSkyLight();
		float daylight = sky ? MathHelper.clamp((world.getSunBrightness(partialTicks) - 0.2f) / 0.8f, 0f, 1f) : 1f;
		daylight += (1f - daylight) * nightVision;
		float rain = world.getRainStrength(partialTicks);
		float thunder = world.getThunderStrength(partialTicks);
		long timeOfDay = world.getWorldTime();
		float season = FogProfiles.seasonPosition();

		for (int n = 0; n < profiles.size(); n++) {
			FogProfile p = profiles.get(n);
			float d = p.dryDensity(timeOfDay, sky, season, FogProfiles.eventWeights());
			if (p.heightMode == FogProfile.HeightMode.CAVE) {
				profileDensity[n] = profileDryDensity[n] = MathHelper.clamp(d / FogProfile.MAX_DENSITY, 0f, 1f);
				profileWind[n] = p.wind;
				System.arraycopy(p.color, 0, profileColor[n], 0, 3);
				continue;
			}
			// the world's rain strength is global, so dry biomes take the density without it
			profileDryDensity[n] = MathHelper.clamp(d / FogProfile.MAX_DENSITY, 0f, 1f);
			profileDensity[n] = MathHelper.clamp(d * p.stormFactor(rain, thunder) / FogProfile.MAX_DENSITY, 0f, 1f);
			profileWind[n] = p.windIn(rain);
			for (int c = 0; c < 3; c++)
				profileColor[n][c] = p.nightColor[c] + (p.color[c] - p.nightColor[c]) * daylight;
		}
	}

	private int lookUpColumn(World world, int dimension, int x, int z) {
		// isBlockLoaded is always true on the client, and a missing chunk comes back blank with a made-up biome
		Chunk chunk = world.getChunkProvider().getLoadedChunk(x >> 4, z >> 4);
		if (chunk == null || chunk.isEmpty()) return -1;
		// Y 0 gives the surface biome even with cave biome mods installed
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, 0, z);
		// not getHeight: glass lets light through, so the light height map would put the floor under a glass roof
		int top = MathHelper.clamp(world.getPrecipitationHeight(pos).getY(), 0, worldTop - 1);
		Biome biome = world.getBiome(pos);
		// the sea waves only go on water at sea level, so ponds and rivers above it stay still
		pos.setY(top - 1);
		int seaBit = top == world.getSeaLevel() && world.getBlockState(pos).getMaterial() == Material.WATER
				&& BiomeDictionary.hasType(biome, BiomeDictionary.Type.OCEAN) ? SEA : 0;
		int index = FogProfiles.areaIndexAt(dimension, x, z, false);
		if (index < 0) index = FogProfiles.indexOf(biome, dimension, false);
		if (index < 0) return pack(0, top, top, false, false) | seaBit;
		FogProfile profile = profiles.get(index);
		boolean dry = !biome.canRain() && !biome.getEnableSnow();

		// Absolute fogs without a sky search down from top_y so they find the floor under the Nether roof, not the roof
		boolean underRoof = profile.heightMode == FogProfile.HeightMode.ABSOLUTE && !world.provider.hasSkyLight();
		int start = underRoof ? Math.min(top, (int) profile.topY) : top;
		int floor = underRoof ? Math.max(0, start - FLOOR_SEARCH) : top;
		boolean covered = false;
		for (int y = start; y > Math.max(0, start - FLOOR_SEARCH); y--) {
			pos.setY(y);
			IBlockState state = world.getBlockState(pos);
			Material material = state.getMaterial();
			if (material.isLiquid()) {
				floor = y + 1;
				break;
			}
			if (FogEffects.passesThrough(world, pos, state, material)) continue;
			floor = y + 1;
			// they fill under overhangs in the Nether, so lifting them there would leave holes
			covered = !underRoof && isOpenBelow(world, pos, y);
			break;
		}
		if (floor < profile.bottomY) {
			floor = (int) profile.bottomY;
			covered = false;
		}
		return pack(index + 1, top, MathHelper.clamp(floor, 0, worldTop - 1), dry, covered) | seaBit;
	}

	private int lookUpCave(World world, int dimension, int x, int z) {
		Chunk chunk = world.getChunkProvider().getLoadedChunk(x >> 4, z >> 4);
		if (chunk == null || chunk.isEmpty()) return -1;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, sampleY, z);
		int index = FogProfiles.areaIndexAt(dimension, x, z, true);
		if (index < 0) index = FogProfiles.indexOf(world.getBiome(pos), dimension, true);
		if (index < 0) return 0;

		// air above the ground is open sky, not cave, even under a tree
		int top = world.provider.hasSkyLight() ? openSkyFloor(world, pos) : worldTop;
		// out in the open the column would count as rock and pull the mist up to the camera's layer
		if (sampleY >= top) return 0;
		int air = -1;
		for (int d = 0; d <= CAVE_AIR_SEARCH && air < 0; d++) {
			if (isCaveAir(world, pos, sampleY + d, top)) air = sampleY + d;
			else if (d > 0 && isCaveAir(world, pos, sampleY - d, top)) air = sampleY - d;
		}
		if (air < 0) return pack(index + 1, 0, 0, false, false);

		int floor = Math.max(1, air - CAVE_FLOOR_SEARCH);
		for (int y = air - 1; y >= Math.max(1, air - CAVE_FLOOR_SEARCH); y--) {
			pos.setY(y);
			Material material = world.getBlockState(pos).getMaterial();
			if (material.isLiquid() || material.blocksMovement()) {
				floor = y + 1;
				break;
			}
		}
		return pack(index + 1, 0, MathHelper.clamp(floor, 1, worldTop - 1), false, false);
	}

	private int openSkyFloor(World world, BlockPos.MutableBlockPos pos) {
		int top = MathHelper.clamp(world.getPrecipitationHeight(pos).getY(), 0, worldTop - 1);
		for (int y = top; y > Math.max(0, top - FLOOR_SEARCH); y--) {
			pos.setY(y);
			IBlockState state = world.getBlockState(pos);
			Material material = state.getMaterial();
			if (material.isLiquid() || !FogEffects.passesThrough(world, pos, state, material)) return y + 1;
		}
		return Math.max(0, top - FLOOR_SEARCH);
	}

	private float caveLight(World world, int x, int y, int z, int skySubtracted, float gamma) {
		BlockPos pos = new BlockPos(x, MathHelper.clamp(y, 0, worldTop - 1), z);
		int level = world.getLightFor(EnumSkyBlock.BLOCK, pos);
		if (world.provider.hasSkyLight()) {
			level = Math.max(level, world.getLightFor(EnumSkyBlock.SKY, pos) - skySubtracted);
		}
		float brightness = world.provider.getLightBrightnessTable()[MathHelper.clamp(level, 0, 15)];
		return CAVE_AMBIENT + (1f - CAVE_AMBIENT) * brighten(brightness, gamma);
	}

	private void fillUnknownFloors() {
		for (int pass = 0; pass < 3; pass++) {
			boolean changed = false;
			System.arraycopy(knownFloor, 0, scratchKnown, 0, knownFloor.length);
			for (int z = 0; z < size; z++) {
				for (int x = 0; x < size; x++) {
					int i = z * size + x;
					if (knownFloor[i]) continue;
					float sum = 0f, lightSum = 0f;
					int count = 0;
					for (int dz = -1; dz <= 1; dz++) {
						for (int dx = -1; dx <= 1; dx++) {
							int j = clampIndex(z + dz) * size + clampIndex(x + dx);
							if (knownFloor[j]) {
								sum += floorY[j];
								lightSum += light[j];
								count++;
							}
						}
					}
					if (count > 0) {
						scratch[i] = sum / count;
						scratchLight[i] = lightSum / count;
						scratchKnown[i] = true;
						changed = true;
					}
				}
			}
			for (int i = 0; i < size * size; i++) {
				if (scratchKnown[i] && !knownFloor[i]) {
					floorY[i] = scratch[i];
					light[i] = scratchLight[i];
				}
			}
			System.arraycopy(scratchKnown, 0, knownFloor, 0, knownFloor.length);
			if (!changed) break;
		}
		for (int i = 0; i < size * size; i++) {
			if (!knownFloor[i]) {
				floorY[i] = sampleY - 2;
				light[i] = CAVE_AMBIENT;
			}
		}
	}

	private void buildTextures() {
		maxFilter(topY);
		// keeps the blur from lifting absolute fogs off the low ground at valley edges. Not roofs: that would sink
		// them to the ground outside.
		minFilter(floorY, absolute, covered);
		if (!caves) {
			roofFloors(floorY, covered, roofY, size);
			bandEdges(bottomY, profileIndex, floorY, ceilY, size);
		}
		for (int i = 0; i < size * size; i++) {
			if (canopy[i]) ceilY[i] = Math.max(ceilY[i], topY[i]);
			density[i] *= mask[i];
		}
		// Colours are blurred premultiplied by the mask and divided back out below, so borders don't fade to black
		float[][] soft = {mask, density, haze, red, green, blue, ceilY, floorY, thinning, glow, wind, sea};
		for (float[] values : soft) {
			boxBlur(values);
			boxBlur(values);
		}
		if (!caves) {
			// the blur sinks a roof's floor into the room below, which lets the mist in
			for (int i = 0; i < size * size; i++) floorY[i] = Math.max(floorY[i], roofY[i]);
		}

		anyFog = anySea = false;
		slabMinY = MAX_HEIGHT;
		slabMaxY = 0f;
		gridPixels.clear();
		colorPixels.clear();
		stylePixels.clear();
		for (int i = 0; i < size * size; i++) {
			if (density[i] > MIN_DENSITY) {
				anyFog = true;
				slabMinY = Math.min(slabMinY, floorY[i] - 2f);
				slabMaxY = Math.max(slabMaxY, ceilY[i] + 4f);
			}
			float weight = mask[i] > 0.001f ? 1f / mask[i] : 0f;
			gridPixels.putShort(toShort(density[i]));
			gridPixels.putShort(toShort(floorY[i] / MAX_HEIGHT));
			gridPixels.putShort(toShort(ceilY[i] / MAX_HEIGHT));
			gridPixels.putShort(toShort(sea[i]));
			if (sea[i] > 0.01f) anySea = true;
			colorPixels.put(toByte(red[i] * weight));
			colorPixels.put(toByte(green[i] * weight));
			colorPixels.put(toByte(blue[i] * weight));
			colorPixels.put(toByte(haze[i] * weight));
			stylePixels.put(toByte(thinning[i] * weight));
			stylePixels.put(toByte(glow[i] * weight));
			stylePixels.put(toByte(wind[i] * weight));
			stylePixels.put((byte) 0);
		}
		gridPixels.flip();
		colorPixels.flip();
		stylePixels.flip();
		if (!anyFog && !anySea) return;

		gridTex = upload(gridTex, gridPixels, GL11.GL_RGBA16, GL11.GL_UNSIGNED_SHORT);
		colorTex = upload(colorTex, colorPixels, GL11.GL_RGBA8, GL11.GL_UNSIGNED_BYTE);
		styleTex = upload(styleTex, stylePixels, GL11.GL_RGBA8, GL11.GL_UNSIGNED_BYTE);
	}

	private int upload(int id, ByteBuffer pixels, int internalFormat, int type) {
		boolean create = id == -1;
		if (create) id = GL11.glGenTextures();
		int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
		GlStateManager.bindTexture(id);
		GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
		if (create) {
			GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
			GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
			GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
			GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
			GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, size, size, 0, GL11.GL_RGBA, type, pixels);
		} else {
			GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, size, size, GL11.GL_RGBA, type, pixels);
		}
		GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
		GlStateManager.bindTexture(previous);
		return id;
	}

	private void boxBlur(float[] values) {
		for (int z = 0; z < size; z++) {
			for (int x = 0; x < size; x++) {
				float sum = 0f;
				for (int dx = -1; dx <= 1; dx++) sum += values[z * size + clampIndex(x + dx)];
				scratch[z * size + x] = sum / 3f;
			}
		}
		for (int z = 0; z < size; z++) {
			for (int x = 0; x < size; x++) {
				float sum = 0f;
				for (int dz = -1; dz <= 1; dz++) sum += scratch[clampIndex(z + dz) * size + x];
				values[z * size + x] = sum / 3f;
			}
		}
	}

	private void maxFilter(float[] values) {
		for (int z = 0; z < size; z++) {
			for (int x = 0; x < size; x++) {
				float best = values[z * size + x];
				for (int dz = -1; dz <= 1; dz++)
					for (int dx = -1; dx <= 1; dx++)
						best = Math.max(best, values[clampIndex(z + dz) * size + clampIndex(x + dx)]);
				scratch[z * size + x] = best;
			}
		}
		System.arraycopy(scratch, 0, values, 0, values.length);
	}

	private void minFilter(float[] values, boolean[] only, boolean[] except) {
		for (int z = 0; z < size; z++) {
			for (int x = 0; x < size; x++) {
				float best = values[z * size + x];
				if (only[z * size + x] && !except[z * size + x]) {
					for (int dz = -1; dz <= 1; dz++)
						for (int dx = -1; dx <= 1; dx++)
							best = Math.min(best, values[clampIndex(z + dz) * size + clampIndex(x + dx)]);
				}
				scratch[z * size + x] = best;
			}
		}
		System.arraycopy(scratch, 0, values, 0, values.length);
	}

	private int clampIndex(int i) {
		return i < 0 ? 0 : i >= size ? size - 1 : i;
	}
}
