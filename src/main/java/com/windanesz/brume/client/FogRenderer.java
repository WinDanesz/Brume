package com.windanesz.brume.client;

import com.windanesz.brume.Brume;
import com.windanesz.brume.Settings;
import com.windanesz.brume.fog.FogProfile;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.MobEffects;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import net.minecraftforge.client.event.EntityViewRenderEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.commons.io.IOUtils;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.*;
import org.lwjgl.util.vector.Matrix4f;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

@Mod.EventBusSubscriber(modid = Brume.MODID, value = Side.CLIENT)
public final class FogRenderer {

	private static final ResourceLocation VERTEX_SHADER = new ResourceLocation(Brume.MODID, "shaders/fog.vsh");
	private static final ResourceLocation FRAGMENT_SHADER = new ResourceLocation(Brume.MODID, "shaders/fog.fsh");
	// must match the noise scale in fog.fsh
	private static final double NOISE_PERIOD = 192.0;
	private static final int NOISE_SIZE = 64;
	// blocks a tick at full wind, about 8 a second
	private static final double WIND_SPEED = 0.4;
	private static final double GUST = 0.35, GUST_PERIOD = 360.0, FLURRY = 0.15, FLURRY_PERIOD = 110.0;
	private static final int DEPTH_UNIT = 2, GRID_UNIT = 3, NOISE_UNIT = 4, COLOR_UNIT = 5, STYLE_UNIT = 6;

	private static final FogGrid surface = new FogGrid(false);
	private static final FogGrid caves = new FogGrid(true);
	private static final Map<String, Integer> uniforms = new HashMap<>();
	private static final FloatBuffer matrixBuffer = BufferUtils.createFloatBuffer(16);
	private static final FloatBuffer invProj = BufferUtils.createFloatBuffer(16);
	private static final FloatBuffer invView = BufferUtils.createFloatBuffer(16);
	private static final Matrix4f matrix = new Matrix4f();
	private static boolean broken;
	// kept apart from broken so a resource reload can try the shader again
	private static boolean shaderFailed;
	private static int program;
	private static int depthFbo = -1, depthTex = -1, noiseTex = -1;
	private static int depthWidth, depthHeight;
	private static boolean depthStencil;
	private static boolean checkedBlit;
	private static float fogR, fogG, fogB;
	private static float flash;
	private static double flashTicks;

	private static boolean optifineChecked;
	private static Field optifineShaderPackLoaded;
	private static Method optifineIsFastRender;
	private static Method optifineIsAntialiasing;
	private static long lastOptifineCheck;
	@Nullable
	private static String optifineBlockReason;

	private FogRenderer() {
	} // no instances

	public static void init() {
		// F3+T or a resource pack change: rebuild the program from the possibly overridden shaders
		((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager()).registerReloadListener(manager -> {
			if (program != 0) GL20.glDeleteProgram(program);
			program = 0;
			shaderFailed = false;
			uniforms.clear();
		});
	}

	public static String status() {
		String reason = offReason();
		return reason == null ? "on" : "off: " + reason;
	}

	@Nullable
	private static String offReason() {
		if (broken) return "it failed earlier, see the log";
		if (shaderFailed) return "the fog shader failed to load, see the log (F3+T tries again)";
		if (!Settings.generalSettings.enable_fog) return "Enable Fog is false in the config";
		// before supported(), since OptiFine turns framebuffers off for Fast Render and Antialiasing
		String optifine = optifineOffReason();
		if (optifine != null) return optifine;
		if (!supported()) return "this GPU or setting can't run it (needs framebuffers, shaders and OpenGL 3.0)";
		return null;
	}

	@SubscribeEvent(priority = EventPriority.LOWEST)
	public static void onFogColors(EntityViewRenderEvent.FogColors event) {
		fogR = event.getRed();
		fogG = event.getGreen();
		fogB = event.getBlue();
	}

	@SubscribeEvent
	public static void onWorldLoad(WorldEvent.Load event) {
		if (event.getWorld().isRemote) event.getWorld().addEventListener(new BlockChangeListener());
	}

	@SubscribeEvent
	public static void onWorldUnload(WorldEvent.Unload event) {
		if (event.getWorld().isRemote) {
			surface.reset();
			caves.reset();
		}
	}

	@SubscribeEvent
	public static void onRenderWorldLast(RenderWorldLastEvent event) {
		Minecraft mc = Minecraft.getMinecraft();
		World world = mc.world;
		Entity view = mc.getRenderViewEntity();
		if (world == null || view == null || offReason() != null) return;
		if (view.isInsideOfMaterial(Material.WATER) || view.isInsideOfMaterial(Material.LAVA)) return;
		// vanilla pulls its fog in to 5 blocks, and the mist would glow through the dark
		if (view instanceof EntityLivingBase && ((EntityLivingBase) view).isPotionActive(MobEffects.BLINDNESS)) return;
		// a portal or camera mod is drawing the world into its own target, and the depth copy only reads ours
		if (GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING) != mc.getFramebuffer().framebufferObject) return;

		mc.profiler.startSection("brume");
		try {
			float partialTicks = event.getPartialTicks();
			double feetX = view.lastTickPosX + (view.posX - view.lastTickPosX) * partialTicks;
			double feetY = view.lastTickPosY + (view.posY - view.lastTickPosY) * partialTicks;
			double feetZ = view.lastTickPosZ + (view.posZ - view.lastTickPosZ) * partialTicks;

			double eyeY = feetY + view.getEyeHeight();
			float distance = Math.min(Settings.generalSettings.max_distance, mc.gameSettings.renderDistanceChunks * 16f);
			float nightVision = view instanceof EntityLivingBase ? nightVision((EntityLivingBase) view) : 0f;
			float gamma = mc.gameSettings.gammaSetting;
			surface.update(world, feetX, eyeY, feetZ, distance, partialTicks, nightVision, gamma);
			caves.update(world, feetX, eyeY, feetZ, distance, partialTicks, nightVision, gamma);
			// so the haze doesn't glow through cave walls. Empty chunk sections report full sky light even in the End.
			float sky = world.provider.hasSkyLight() ? world.getLightFor(EnumSkyBlock.SKY, new BlockPos(feetX, eyeY, feetZ)) / 15f : 0f;
			float haze = (float) Settings.generalSettings.sun_haze * sky * sky;
			boolean waves = surface.anySea && Settings.generalSettings.sea_effects && Settings.generalSettings.sea_waves > 0.0;
			if (surface.anyFog || waves || caves.anyFog || haze > 0f)
				render(mc, world, feetX, feetY, feetZ, distance, haze, partialTicks);
		} catch (Exception e) {
			Brume.logger.error("Fog rendering failed and has been turned off for this session", e);
			broken = true;
		} finally {
			mc.profiler.endSection();
		}
	}

	// Vanilla flickers it in the last 10 seconds, too fast for grids that rebuild once a second
	private static float nightVision(EntityLivingBase entity) {
		PotionEffect effect = entity.getActivePotionEffect(MobEffects.NIGHT_VISION);
		if (effect == null) return 0f;
		return effect.getDuration() > 200 ? 1f : 0.7f;
	}

	private static void render(Minecraft mc, World world, double feetX, double feetY, double feetZ, float distance, float haze, float partialTicks) {
		if (program == 0 && !shaderFailed) program = createProgram(mc);
		if (program == 0) return;

		// before anything below touches the matrices
		if (!readInverse(GL11.GL_PROJECTION_MATRIX, invProj) || !readInverse(GL11.GL_MODELVIEW_MATRIX, invView)) return;

		Framebuffer fb = mc.getFramebuffer();
		if (!copyDepth(fb)) return;
		if (noiseTex == -1) noiseTex = createNoiseTexture();

		Settings.GeneralSettings settings = Settings.generalSettings;

		try {
			GL20.glUseProgram(program);
			GL20.glUniform1i(uniform("depthTex"), DEPTH_UNIT);
			GL20.glUniform1i(uniform("gridTex"), GRID_UNIT);
			GL20.glUniform1i(uniform("noiseTex"), NOISE_UNIT);
			GL20.glUniform1i(uniform("colorTex"), COLOR_UNIT);
			GL20.glUniform1i(uniform("styleTex"), STYLE_UNIT);
			GL20.glUniformMatrix4(uniform("invProj"), false, invProj);
			GL20.glUniformMatrix4(uniform("invView"), false, invView);
			GL20.glUniform2f(uniform("depthTexSize"), depthWidth, depthHeight);
			GL20.glUniform1f(uniform("feetY"), (float) feetY);
			GL20.glUniform1f(uniform("heightScale"), FogGrid.MAX_HEIGHT);
			GL20.glUniform3f(uniform("noiseOffset"), (float) wrap(feetX), (float) wrap(feetY), (float) wrap(feetZ));
			double ticks = world.getTotalWorldTime() + (double) partialTicks;
			GL20.glUniform1f(uniform("time"), (float) ((world.getTotalWorldTime() % 2_400_000L) + partialTicks));
			setWindUniforms(ticks);
			GL20.glUniform1f(uniform("flash"), lightningFlash(world, ticks));
			// still water's surface is 8/9 of the way up its block
			GL20.glUniform1f(uniform("seaY"), world.getSeaLevel() - 1f / 9f);
			GL20.glUniform1f(uniform("seaStorm"), Math.min(1f, world.getRainStrength(partialTicks) * 0.6f + world.getThunderStrength(partialTicks) * 0.4f));
			GL20.glUniform1f(uniform("seaStrength"), world.provider.hasSkyLight() && settings.sea_effects ? (float) settings.sea_waves : 0f);
			GL20.glUniform1f(uniform("maxDensity"), (float) (FogProfile.MAX_DENSITY * settings.density_scale));
			GL20.glUniform1f(uniform("minDensity"), FogGrid.MIN_DENSITY);
			GL20.glUniform1f(uniform("maxDist"), distance);
			GL20.glUniform3f(uniform("fogColor"), fogR, fogG, fogB);
			GL20.glUniform1f(uniform("patchiness"), (float) settings.patchiness);
			GL20.glUniform1f(uniform("maxSteps"), settings.max_steps);
			GL20.glUniform1f(uniform("maxThinning"), FogGrid.MAX_THINNING);
			GL20.glUniform1f(uniform("hazeDist"), mc.gameSettings.renderDistanceChunks * 16f);
			setSunUniforms(world, partialTicks, (float) (settings.sun_glow * FogProfile.MAX_SUN_GLOW), haze);

			GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + DEPTH_UNIT);
			GlStateManager.bindTexture(depthTex);
			GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + NOISE_UNIT);
			GL11.glBindTexture(GL12.GL_TEXTURE_3D, noiseTex);
			GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);

			GlStateManager.disableDepth();
			GlStateManager.depthMask(false);
			GlStateManager.disableAlpha();
			GlStateManager.disableCull();
			GlStateManager.disableFog();
			GlStateManager.enableBlend();
			// scene * transmittance + mist
			GlStateManager.tryBlendFuncSeparate(
					GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.SRC_ALPHA,
					GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE);

			GL20.glUniform1f(uniform("hazeOnly"), 0f);
			if (surface.anyFog || surface.anySea && settings.sea_effects) draw(surface, feetX, feetZ, 0.25f);
			GL20.glUniform1f(uniform("flash"), 0f);
			GL20.glUniform1f(uniform("seaStrength"), 0f);
			// vanilla's fog colour underground is still the sky's, much too bright for caves
			if (caves.anyFog) draw(caves, feetX, feetZ, 0f);
			if (haze > 0f) {
				GL20.glUniform1f(uniform("hazeOnly"), 1f);
				drawQuad();
			}
		} finally {
			GL20.glUseProgram(0);
			for (int unit = DEPTH_UNIT; unit <= STYLE_UNIT; unit++) {
				GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + unit);
				if (unit == NOISE_UNIT) GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
				else GlStateManager.bindTexture(0);
			}
			GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);

			// plain blendFunc would leave GlStateManager's cached alpha factors stale
			GlStateManager.tryBlendFuncSeparate(
					GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
					GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
			GlStateManager.disableBlend();
			GlStateManager.enableAlpha();
			GlStateManager.enableCull();
			GlStateManager.depthMask(true);
			GlStateManager.enableDepth();
		}
	}

	private static void draw(FogGrid grid, double feetX, double feetZ, float fogMix) {
		GL20.glUniform2f(uniform("gridOffset"), (float) (feetX - grid.originX * FogGrid.COLUMN), (float) (feetZ - grid.originZ * FogGrid.COLUMN));
		GL20.glUniform2f(uniform("slabY"), grid.slabMinY, grid.slabMaxY);
		GL20.glUniform1f(uniform("fogMix"), fogMix);
		GL20.glUniform1f(uniform("gridSize"), grid.size * FogGrid.COLUMN);
		GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + GRID_UNIT);
		GlStateManager.bindTexture(grid.gridTex);
		GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + COLOR_UNIT);
		GlStateManager.bindTexture(grid.colorTex);
		GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + STYLE_UNIT);
		GlStateManager.bindTexture(grid.styleTex);
		GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
		drawQuad();
	}

	private static void drawQuad() {
		Tessellator tessellator = Tessellator.getInstance();
		BufferBuilder buffer = tessellator.getBuffer();
		buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION);
		buffer.pos(-1, -1, 0).endVertex();
		buffer.pos(1, -1, 0).endVertex();
		buffer.pos(1, 1, 0).endVertex();
		buffer.pos(-1, 1, 0).endVertex();
		tessellator.draw();
	}

	private static void setSunUniforms(World world, float partialTicks, float strength, float haze) {
		// the sun turns about Z and rises in the east (+X)
		float angle = world.getCelestialAngle(partialTicks) * (float) (Math.PI * 2.0);
		float x = -MathHelper.sin(angle), y = MathHelper.cos(angle);
		float r, g, b;
		if (!world.provider.hasSkyLight()) {
			r = g = b = 0f;
		} else if (y > -0.15f) {
			float up = FogGrid.smoothstep(-0.15f, 0.03f, y) * (1f - 0.75f * FogGrid.smoothstep(0.05f, 0.45f, y));
			float warm = 1f - FogGrid.smoothstep(0f, 0.5f, y);
			r = up;
			g = up * (0.97f - 0.27f * warm);
			b = up * (0.90f - 0.45f * warm);
		} else {
			x = -x;
			y = -y;
			float up = FogGrid.smoothstep(0.15f, 0.3f, y) * 0.25f * world.getCurrentMoonPhaseFactor();
			r = up * 0.70f;
			g = up * 0.78f;
			b = up;
		}
		float clear = 1f - world.getRainStrength(partialTicks) * 0.8f;
		GL20.glUniform3f(uniform("sunDir"), x, y, 0f);
		GL20.glUniform3f(uniform("sunColor"), r * clear * strength, g * clear * strength, b * clear * strength);
		GL20.glUniform3f(uniform("hazeColor"), r * clear * haze, g * clear * haze, b * clear * haze);
	}

	// Speed swells and drops in gusts. The offset is the integral of the speed, so faster gusts don't make it jump.
	private static void setWindUniforms(double ticks) {
		double a = GUST_PERIOD / (Math.PI * 2.0), b = FLURRY_PERIOD / (Math.PI * 2.0);
		double offset = WIND_SPEED * (ticks + GUST * a * Math.sin(ticks / a) + FLURRY * b * Math.sin(ticks / b));
		double gust = 1.0 + GUST * Math.cos(ticks / a) + FLURRY * Math.cos(ticks / b);
		GL20.glUniform1f(uniform("windOffset"), (float) wrap(offset));
		GL20.glUniform1f(uniform("gust"), (float) gust);
	}

	// Vanilla holds its sky flash for two ticks; the mist fades out after it over a few more
	private static float lightningFlash(World world, double ticks) {
		if (world.getLastLightningBolt() > 0) flash = 1f;
		else flash *= (float) Math.exp(-Math.max(0.0, ticks - flashTicks) / 4.0);
		flashTicks = ticks;
		return world.provider.hasSkyLight() ? flash : 0f;
	}

	private static boolean readInverse(int glMatrix, FloatBuffer out) {
		matrixBuffer.clear();
		GL11.glGetFloat(glMatrix, matrixBuffer);
		matrix.load(matrixBuffer);
		if (Matrix4f.invert(matrix, matrix) == null) return false;
		out.clear();
		matrix.store(out);
		out.flip();
		return true;
	}

	// -1 is cached too, so a misspelt or missing uniform is reported once per shader load
	private static int uniform(String name) {
		return uniforms.computeIfAbsent(name, n -> {
			int location = GL20.glGetUniformLocation(program, n);
			if (location == -1)
				Brume.logger.warn("The fog shader has no uniform '{}'; a resource pack may have replaced it", n);
			return location;
		});
	}

	private static double wrap(double v) {
		return v - Math.floor(v / NOISE_PERIOD) * NOISE_PERIOD;
	}

	// MC's depth buffer is a renderbuffer, which shaders can't sample
	private static boolean copyDepth(Framebuffer fb) {
		int w = fb.framebufferTextureWidth, h = fb.framebufferTextureHeight;
		boolean stencil = fb.isStencilEnabled();
		if (depthFbo == -1 || w != depthWidth || h != depthHeight || stencil != depthStencil) {
			if (!createDepthTarget(w, h, stencil)) {
				fb.bindFramebuffer(false);
				return false;
			}
		}

		if (!checkedBlit) {
			// clear errors left by vanilla or other mods, so only the blit's own gets checked
			for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) ;
		}
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fb.framebufferObject);
		GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, depthFbo);
		GL30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
		if (!checkedBlit) {
			checkedBlit = true;
			int error = GL11.glGetError();
			if (error != GL11.GL_NO_ERROR) {
				Brume.logger.warn("Can't copy the depth buffer on this GPU (GL error {}); fog is turned off", error);
				broken = true;
				fb.bindFramebuffer(false);
				return false;
			}
		}
		fb.bindFramebuffer(false);
		return true;
	}

	private static boolean createDepthTarget(int w, int h, boolean stencil) {
		if (depthTex == -1) depthTex = GL11.glGenTextures();
		if (depthFbo == -1) depthFbo = GL30.glGenFramebuffers();
		depthWidth = w;
		depthHeight = h;
		depthStencil = stencil;
		checkedBlit = false;

		int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
		GlStateManager.bindTexture(depthTex);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
		// the blit fails unless this matches MC's renderbuffer format
		if (stencil) {
			GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH24_STENCIL8, w, h, 0, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, (ByteBuffer) null);
		} else {
			GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, w, h, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, (ByteBuffer) null);
		}
		GlStateManager.bindTexture(previous);

		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, depthFbo);
		GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
		GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
		GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,
				stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depthTex, 0);
		GL11.glDrawBuffer(GL11.GL_NONE);
		GL11.glReadBuffer(GL11.GL_NONE);
		int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
		if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
			Brume.logger.warn("The depth copy target is incomplete (status {}); fog is turned off", status);
			broken = true;
			return false;
		}
		return true;
	}

	private static int createNoiseTexture() {
		int n = NOISE_SIZE;
		float[] volume = new float[n * n * n];
		Random rand = new Random(0x5EEDF06L);
		int[] periods = {4, 8, 16};
		float[] weights = {0.55f, 0.30f, 0.15f};
		for (int o = 0; o < periods.length; o++) {
			int p = periods[o];
			float[] lattice = new float[p * p * p];
			for (int i = 0; i < lattice.length; i++) lattice[i] = rand.nextFloat();
			for (int z = 0; z < n; z++) {
				float fz = (float) z * p / n;
				int z0 = (int) fz, z1 = (z0 + 1) % p;
				float tz = FogGrid.smoothstep(0f, 1f, fz - z0);
				for (int y = 0; y < n; y++) {
					float fy = (float) y * p / n;
					int y0 = (int) fy, y1 = (y0 + 1) % p;
					float ty = FogGrid.smoothstep(0f, 1f, fy - y0);
					for (int x = 0; x < n; x++) {
						float fx = (float) x * p / n;
						int x0 = (int) fx, x1 = (x0 + 1) % p;
						float tx = FogGrid.smoothstep(0f, 1f, fx - x0);
						float c00 = lerp(lattice[(z0 * p + y0) * p + x0], lattice[(z0 * p + y0) * p + x1], tx);
						float c10 = lerp(lattice[(z0 * p + y1) * p + x0], lattice[(z0 * p + y1) * p + x1], tx);
						float c01 = lerp(lattice[(z1 * p + y0) * p + x0], lattice[(z1 * p + y0) * p + x1], tx);
						float c11 = lerp(lattice[(z1 * p + y1) * p + x0], lattice[(z1 * p + y1) * p + x1], tx);
						volume[(z * n + y) * n + x] += weights[o] * lerp(lerp(c00, c10, ty), lerp(c01, c11, ty), tz);
					}
				}
			}
		}
		float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
		for (float v : volume) {
			min = Math.min(min, v);
			max = Math.max(max, v);
		}
		ByteBuffer pixels = BufferUtils.createByteBuffer(volume.length);
		for (float v : volume) pixels.put((byte) (int) ((v - min) / (max - min) * 255f));
		pixels.flip();

		int id = GL11.glGenTextures();
		GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + NOISE_UNIT);
		GL11.glBindTexture(GL12.GL_TEXTURE_3D, id);
		GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
		GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
		GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
		GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
		GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_WRAP_R, GL11.GL_REPEAT);
		GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
		GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_LUMINANCE8, n, n, n, 0, GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE, pixels);
		GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
		GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
		GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
		return id;
	}

	private static float lerp(float a, float b, float t) {
		return a + (b - a) * t;
	}

	private static int createProgram(Minecraft mc) {
		int vertex = 0, fragment = 0, id = 0;
		try {
			vertex = compile(mc, GL20.GL_VERTEX_SHADER, VERTEX_SHADER);
			fragment = compile(mc, GL20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
			id = GL20.glCreateProgram();
			GL20.glAttachShader(id, vertex);
			GL20.glAttachShader(id, fragment);
			GL20.glLinkProgram(id);
			if (GL20.glGetProgrami(id, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
				throw new IllegalStateException("link failed: " + GL20.glGetProgramInfoLog(id, 8192));
			}
			return id;
		} catch (Exception e) {
			Brume.logger.error("The fog shader failed to load; fog is off until resources are reloaded", e);
			shaderFailed = true;
			if (id != 0) GL20.glDeleteProgram(id);
			return 0;
		} finally {
			if (vertex != 0) GL20.glDeleteShader(vertex);
			if (fragment != 0) GL20.glDeleteShader(fragment);
		}
	}

	private static int compile(Minecraft mc, int type, ResourceLocation location) throws Exception {
		String source;
		try (InputStream in = mc.getResourceManager().getResource(location).getInputStream()) {
			source = IOUtils.toString(in, StandardCharsets.UTF_8);
		}
		int id = GL20.glCreateShader(type);
		GL20.glShaderSource(id, source);
		GL20.glCompileShader(id);
		if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
			String log = GL20.glGetShaderInfoLog(id, 8192);
			GL20.glDeleteShader(id);
			throw new IllegalStateException(location + " failed to compile: " + log);
		}
		return id;
	}

	private static boolean supported() {
		return OpenGlHelper.isFramebufferEnabled()
				&& OpenGlHelper.shadersSupported
				&& GLContext.getCapabilities().OpenGL30;
	}

	// Shader packs replace the world framebuffer; Fast Render and Antialiasing make OptiFine turn framebuffers off
	@Nullable
	private static String optifineOffReason() {
		if (!optifineChecked) {
			optifineChecked = true;
			try {
				optifineShaderPackLoaded = Class.forName("net.optifine.shaders.Shaders").getField("shaderPackLoaded");
			} catch (Throwable ignored) {
				optifineShaderPackLoaded = null;
			}
			// default package in 1.12.2
			optifineIsFastRender = optifineConfigMethod("isFastRender");
			// the level in use, which only changes on restart, not the one picked in the menu
			optifineIsAntialiasing = optifineConfigMethod("isAntialiasing");
		}
		if (optifineShaderPackLoaded == null && optifineIsFastRender == null && optifineIsAntialiasing == null) return null;
		// real time, since players switch shader packs while the game is paused
		long now = Minecraft.getSystemTime();
		if (now - lastOptifineCheck < 1000L) return optifineBlockReason;
		lastOptifineCheck = now;
		String reason = null;
		try {
			if (optifineIsFastRender != null && (Boolean) optifineIsFastRender.invoke(null)) {
				reason = "OptiFine's Fast Render is on (Video Settings > Performance)";
			} else if (optifineIsAntialiasing != null && (Boolean) optifineIsAntialiasing.invoke(null)) {
				reason = "OptiFine's Antialiasing is on (Video Settings > Quality, needs a restart)";
			} else if (optifineShaderPackLoaded != null && optifineShaderPackLoaded.getBoolean(null)) {
				reason = "an OptiFine shader pack is on; set Shaders to OFF, (internal) counts as a pack";
			}
		} catch (Throwable ignored) {
			reason = null;
		}
		optifineBlockReason = reason;
		return reason;
	}

	@Nullable
	private static Method optifineConfigMethod(String name) {
		try {
			return Class.forName("Config").getMethod(name);
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static class BlockChangeListener implements IWorldEventListener {

		@Override
		public void notifyBlockUpdate(World world, BlockPos pos, IBlockState oldState, IBlockState newState, int flags) {
			// tile entity syncs resend the same state
			if (oldState == newState) return;
			surface.invalidate(pos.getX(), pos.getZ(), pos.getX(), pos.getZ());
			caves.invalidate(pos.getX(), pos.getZ(), pos.getX(), pos.getZ());
		}

		// fired when a chunk arrives from the server, and for single blocks (doors, buttons, height map changes,
		// tile entity syncs), which wait for the next refresh like notifyBlockUpdate
		@Override
		public void markBlockRangeForRenderUpdate(int x1, int y1, int z1, int x2, int y2, int z2) {
			if (x2 - x1 < FogGrid.COLUMN && z2 - z1 < FogGrid.COLUMN) {
				surface.invalidate(x1, z1, x2, z2);
				caves.invalidate(x1, z1, x2, z2);
			} else {
				surface.invalidateAndLookUp(x1, z1, x2, z2);
				caves.invalidateAndLookUp(x1, z1, x2, z2);
			}
		}

		@Override
		public void notifyLightSet(BlockPos pos) {
		}

		@Override
		public void playSoundToAllNearExcept(@Nullable EntityPlayer player, SoundEvent sound, SoundCategory category, double x, double y, double z, float volume, float pitch) {
		}

		@Override
		public void playRecord(SoundEvent sound, BlockPos pos) {
		}

		@Override
		public void spawnParticle(int particleID, boolean ignoreRange, double x, double y, double z, double xSpeed, double ySpeed, double zSpeed, int... parameters) {
		}

		@Override
		public void spawnParticle(int id, boolean ignoreRange, boolean minimiseParticleLevel, double x, double y, double z, double xSpeed, double ySpeed, double zSpeed, int... parameters) {
		}

		@Override
		public void onEntityAdded(Entity entity) {
		}

		@Override
		public void onEntityRemoved(Entity entity) {
		}

		@Override
		public void broadcastSound(int soundID, BlockPos pos, int data) {
		}

		@Override
		public void playEvent(EntityPlayer player, int type, BlockPos pos, int data) {
		}

		@Override
		public void sendBlockBreakProgress(int breakerId, BlockPos pos, int progress) {
		}
	}
}
