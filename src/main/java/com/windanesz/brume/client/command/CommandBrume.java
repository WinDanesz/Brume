package com.windanesz.brume.client.command;

import com.windanesz.brume.client.FogProfiles;
import com.windanesz.brume.client.FogRenderer;
import com.windanesz.brume.fog.FogArea;
import com.windanesz.brume.fog.FogProfile;
import com.windanesz.brume.fog.FogProfileFiles;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.biome.Biome;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

// Fog areas live on the server, so "area" is passed on to the server's own /brume
public class CommandBrume extends CommandBase {

	@Override
	public String getName() {
		return "brume";
	}

	@Override
	public String getUsage(ICommandSender sender) {
		return "/brume <reload|info|area>";
	}

	@Override
	public boolean checkPermission(MinecraftServer server, ICommandSender sender) {
		return true;
	}

	@Override
	public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
		if (args.length >= 1 && args[0].equals("area")) {
			if (!FogProfiles.serverHasBrume()) throw new CommandException("This server doesn't have Brume, so it has no fog areas");
			Minecraft.getMinecraft().player.sendChatMessage("/brume " + String.join(" ", args));
			return;
		}
		if (args.length != 1) throw new WrongUsageException(getUsage(sender));
		if (args[0].equals("reload")) {
			FogProfileFiles.Problems problems = FogProfiles.load();
			sender.sendMessage(new TextComponentString("Reloaded " + FogProfiles.all().size() + " fog profiles with " + problems.summary()
					+ (problems.any() ? ". Check the log for details." : ".")));
		} else if (args[0].equals("info")) {
			Minecraft mc = Minecraft.getMinecraft();
			Entity view = mc.getRenderViewEntity();
			// the heights the fog grids sample at: cave biome mods only report their biomes underground
			BlockPos eye = new BlockPos(view.posX, view.posY + view.getEyeHeight(), view.posZ);
			Biome surfaceBiome = mc.world.getBiome(new BlockPos(eye.getX(), 0, eye.getZ()));
			Biome caveBiome = mc.world.getBiome(eye);
			int dimension = mc.world.provider.getDimension();
			int surfaceArea = FogProfiles.areaIndexAt(dimension, eye.getX(), eye.getZ(), false);
			int caveArea = FogProfiles.areaIndexAt(dimension, eye.getX(), eye.getZ(), true);
			FogProfile surface = surfaceArea >= 0 ? FogProfiles.all().get(surfaceArea) : FogProfiles.get(surfaceBiome, dimension, false);
			FogProfile cave = caveArea >= 0 ? FogProfiles.all().get(caveArea) : FogProfiles.get(caveBiome, dimension, true);
			String biomes = surfaceBiome == caveBiome ? "Biome: " + surfaceBiome.getRegistryName()
					: "Surface biome: " + surfaceBiome.getRegistryName() + ", cave biome: " + caveBiome.getRegistryName();
			sender.sendMessage(new TextComponentString(biomes + ", surface fog: " + (surface == null ? "none" : surface.name)
					+ ", cave fog: " + (cave == null ? "none" : cave.name)));
			List<String> here = new ArrayList<>();
			for (FogArea area : FogProfiles.areasAt(dimension, eye.getX(), eye.getZ())) {
				here.add(area.name + " (" + area.profile + (FogProfiles.hasAreaProfile(area) ? "" : ", which the server didn't send") + ")");
			}
			if (!here.isEmpty()) {
				sender.sendMessage(new TextComponentString("Fog areas here, the last one wins: " + String.join(", ", here)));
			}
			List<String> held = new ArrayList<>();
			for (FogProfile p : FogProfiles.heldBack(surfaceBiome, dimension, false)) held.add(p.name);
			for (FogProfile p : FogProfiles.heldBack(caveBiome, dimension, true)) held.add(p.name);
			if (!held.isEmpty()) {
				sender.sendMessage(new TextComponentString("Held back by stages, the season or the events: " + String.join(", ", held)));
			}
			long day = FogProfile.fogDay(mc.world.getWorldTime());
			for (FogProfile p : new FogProfile[]{surface, cave}) {
				if (p == null || p.chance >= 1f) continue;
				sender.sendMessage(new TextComponentString(p.name + " comes out on " + Math.round(p.chance * 100) + "% of days. Today: "
						+ (p.comesOutOn(day) ? "yes" : "no") + ", tomorrow: " + (p.comesOutOn(day + 1) ? "yes" : "no")));
			}
			float season = FogProfiles.seasonPosition();
			if (season >= 0f) {
				List<String> names = new ArrayList<>(FogProfile.seasonNamesAt(season));
				Collections.sort(names);
				sender.sendMessage(new TextComponentString("Season: " + String.join(", ", names)));
			}
			if (!FogProfiles.eventsNow().isEmpty()) {
				List<String> names = new ArrayList<>(FogProfiles.eventsNow());
				Collections.sort(names);
				sender.sendMessage(new TextComponentString("Hyxcate events: " + String.join(", ", names)));
			}
			sender.sendMessage(new TextComponentString("Brume is " + FogRenderer.status() + "; " + FogProfiles.all().size() + " profiles loaded."));
		} else {
			throw new WrongUsageException(getUsage(sender));
		}
	}

	@Override
	public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, @Nullable BlockPos targetPos) {
		// "area" and what follows come from the server's /brume, when it has one and the player may use it
		return args.length == 1 ? getListOfStringsMatchingLastWord(args, Arrays.asList("reload", "info")) : Collections.emptyList();
	}
}
