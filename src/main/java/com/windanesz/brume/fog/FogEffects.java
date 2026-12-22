package com.windanesz.brume.fog;

import com.windanesz.brume.Brume;
import com.windanesz.brume.Settings;
import com.windanesz.brume.integration.gamestages.BrumeGameStagesIntegration;
import com.windanesz.brume.integration.hyxcate.BrumeHyxcateIntegration;
import com.windanesz.brume.integration.sereneseasons.BrumeSereneSeasonsIntegration;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHugeMushroom;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

// Gives players, and mobs where a profile has "affects_mobs", the "effects" and "damage" of the fog they stand in. It goes
// by the server's own profiles: the fog a player sees comes from their own files, which they could edit to dodge the effects.
// Mobs have no stages, so they count as having none.
@Mod.EventBusSubscriber(modid = Brume.MODID)
public final class FogEffects {

	private static final int CHECK_TICKS = 20;
	// topped up once it runs below a check's worth, so poison and wither damage still lands on time
	private static final int DURATION = 80;
	// the fog renderer draws nothing thinner
	private static final float MIN_DENSITY = 0.004f;
	private static final int FLOOR_SEARCH = 48;

	private static List<FogProfile> profiles = Collections.emptyList();
	private static Map<String, Integer> byName = Collections.emptyMap();
	private static Map<Biome, int[]> byBiome = Collections.emptyMap();
	// per profile, its effects with the potions looked up
	private static List<Map<Potion, Integer>> potions = Collections.emptyList();
	private static boolean anyEffects, anyMobEffects;
	private static final Set<Potion> brokenInstants = new HashSet<>();

	private FogEffects() {
	} // no instances

	static void setProfiles(List<FogProfile> loaded, FogProfileFiles.Problems problems) {
		List<Map<Potion, Integer>> found = new ArrayList<>();
		Map<String, Integer> names = new HashMap<>();
		boolean any = false, anyMobs = false;
		for (FogProfile profile : loaded) {
			Map<Potion, Integer> effects = new LinkedHashMap<>();
			for (Map.Entry<ResourceLocation, Integer> effect : profile.effects.entrySet()) {
				ResourceLocation id = effect.getKey();
				Potion potion = ForgeRegistries.POTIONS.getValue(id);
				if (potion != null) {
					effects.put(potion, effect.getValue());
				} else if (id.getNamespace().equals("minecraft") || Loader.isModLoaded(id.getNamespace())) {
					problems.warn("Fog profile {}.json names the effect {}, which doesn't exist", profile.name, id);
				}
			}
			boolean hurts = !effects.isEmpty() || profile.damage != null;
			any |= hurts;
			anyMobs |= hurts && profile.affectsMobs;
			names.put(profile.name, found.size());
			found.add(effects);
		}
		profiles = Collections.unmodifiableList(new ArrayList<>(loaded));
		byName = names;
		byBiome = FogProfile.matchBiomes(profiles);
		potions = found;
		anyEffects = any;
		anyMobEffects = anyMobs;
	}

	// Planks and slabs are Material.WOOD too, and those are roofs
	public static boolean passesThrough(World world, BlockPos pos, IBlockState state, Material material) {
		Block block = state.getBlock();
		return !material.blocksMovement() || block.isLeaves(state, world, pos) || block.isWood(world, pos)
				|| block instanceof BlockHugeMushroom;
	}

	@SubscribeEvent
	public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
		if (event.phase != TickEvent.Phase.END || !anyEffects || !(event.player instanceof EntityPlayerMP)) return;
		EntityPlayerMP player = (EntityPlayerMP) event.player;
		if (player.ticksExisted % CHECK_TICKS != 0 || !Settings.generalSettings.fog_effects || player.isSpectator()
				|| player.isCreative() || player.getServer() == null) return;
		// players without Brume can't see the fog
		if (!FogAreaManager.hasBrume(player)) return;
		affect(player, player.getServer(), BrumeGameStagesIntegration.stagesOf(player), false);
	}

	@SubscribeEvent
	public static void onLivingUpdate(LivingEvent.LivingUpdateEvent event) {
		// EntityLiving leaves out players and armour stands
		if (!anyMobEffects || !(event.getEntityLiving() instanceof EntityLiving)) return;
		EntityLiving mob = (EntityLiving) event.getEntityLiving();
		// spread over the second rather than checking every mob on the same tick
		if (mob.world.isRemote || (mob.ticksExisted + mob.getEntityId()) % CHECK_TICKS != 0
				|| !Settings.generalSettings.fog_effects || mob.getServer() == null) return;
		affect(mob, mob.getServer(), stage -> false, true);
	}

	private static void affect(EntityLivingBase entity, MinecraftServer server, Predicate<String> stages, boolean mob) {
		World world = entity.world;
		float season = BrumeSereneSeasonsIntegration.seasonPosition(world);
		Set<String> seasonNow = season < 0f ? null : FogProfile.seasonNamesAt(season);
		Set<String> events = BrumeHyxcateIntegration.runningEvents(world);
		// no fade here: a second's check only needs to know whether the mist is there
		Map<String, Float> eventWeights = new HashMap<>();
		for (String running : events) eventWeights.put(running, 1f);
		Predicate<FogProfile> allowed = p -> p.allowedByStages(stages) && p.allowedBySeason(seasonNow) && p.allowedByEvent(events);
		List<FogArea> areas = new ArrayList<>(FogAreaManager.get(server).areas());

		int dimension = world.provider.getDimension();
		int x = MathHelper.floor(entity.posX), z = MathHelper.floor(entity.posZ);
		BlockPos feet = new BlockPos(x, MathHelper.floor(entity.posY), z);
		for (boolean cave : new boolean[]{false, true}) {
			// Y 0 gives the surface biome even with cave biome mods installed
			Biome biome = world.getBiome(cave ? feet : new BlockPos(x, 0, z));
			int index = indexAt(areas, biome, dimension, x, z, cave, allowed);
			if (index < 0) continue;
			FogProfile profile = profiles.get(index);
			// the profile that applies, not the next one down, decides: a mist that spares mobs spares them
			if (mob && !profile.affectsMobs || potions.get(index).isEmpty() && profile.damage == null) continue;
			float density = profile.dryDensity(world.getWorldTime(), world.provider.hasSkyLight(), season, eventWeights);
			if (biome.canRain() || biome.getEnableSnow()) density *= profile.stormFactor(world.getRainStrength(1f), world.getThunderStrength(1f));
			if (density < MIN_DENSITY) continue;

			boolean underRoof = profile.heightMode == FogProfile.HeightMode.ABSOLUTE && !world.provider.hasSkyLight();
			float floor = Math.max(floorBelow(world, x, z, underRoof ? (int) profile.topY : Integer.MAX_VALUE), profile.bottomY);
			// a roof overhead, or rock, keeps the surface mist out and the cave mist in
			boolean below = entity.posY < floor - 0.5;
			boolean inside;
			if (cave) {
				inside = below || !world.provider.hasSkyLight();
			} else {
				float ceiling = profile.heightMode == FogProfile.HeightMode.ABSOLUTE ? profile.topY : floor + profile.height;
				inside = !below && entity.posY < ceiling;
			}
			if (!inside) continue;
			apply(entity, potions.get(index));
			if (profile.damage != null) entity.attackEntityFrom(profile.damage.source, profile.damage.amount);
		}
	}

	// Areas first, the newest winning; one held back by stages, the season or the events lets the next one, or the biome, through
	private static int indexAt(List<FogArea> areas, Biome biome, int dimension, int x, int z, boolean cave, Predicate<FogProfile> allowed) {
		for (int a = areas.size() - 1; a >= 0; a--) {
			FogArea area = areas.get(a);
			Integer i = byName.get(area.profile);
			if (i == null || !area.contains(dimension, x, z)) continue;
			FogProfile profile = profiles.get(i);
			if ((profile.heightMode == FogProfile.HeightMode.CAVE) == cave && allowed.test(profile)) return i;
		}
		int[] matches = byBiome.get(biome);
		if (matches == null) return -1;
		for (int i : matches) {
			FogProfile profile = profiles.get(i);
			if ((profile.heightMode == FogProfile.HeightMode.CAVE) == cave && profile.appliesIn(dimension) && allowed.test(profile)) return i;
		}
		return -1;
	}

	// Where the mist settles, searching down from the sky, or from below the Nether roof
	private static int floorBelow(World world, int x, int z, int below) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, 0, z);
		int start = Math.min(world.getPrecipitationHeight(pos).getY(), below);
		for (int y = start; y > Math.max(0, start - FLOOR_SEARCH); y--) {
			pos.setY(y);
			IBlockState state = world.getBlockState(pos);
			Material material = state.getMaterial();
			if (material.isLiquid() || !passesThrough(world, pos, state, material)) return y + 1;
		}
		return Math.max(0, start - FLOOR_SEARCH);
	}

	private static void apply(EntityLivingBase entity, Map<Potion, Integer> effects) {
		for (Map.Entry<Potion, Integer> effect : effects.entrySet()) {
			Potion potion = effect.getKey();
			int amplifier = effect.getValue();
			// a timed instant effect would hit every tick
			if (potion.isInstant()) {
				if (brokenInstants.contains(potion)) continue;
				try {
					potion.affectEntity(null, null, entity, amplifier, 1.0);
				} catch (RuntimeException e) {
					// vanilla's instant potions take a null source, but a modded one may not, and this runs in the server tick
					brokenInstants.add(potion);
					Brume.logger.error("The instant effect {} doesn't work without a source, so fog won't give it any more", potion.getRegistryName(), e);
				}
				continue;
			}
			PotionEffect current = entity.getActivePotionEffect(potion);
			if (current != null && (current.getAmplifier() > amplifier
					|| current.getAmplifier() == amplifier && current.getDuration() > CHECK_TICKS)) continue;
			entity.addPotionEffect(new PotionEffect(potion, DURATION, amplifier, true, false));
		}
	}
}
