package com.windanesz.brume.client.command;

import com.windanesz.brume.client.FogProfile;
import com.windanesz.brume.client.FogProfiles;
import com.windanesz.brume.client.FogRenderer;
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

public class CommandBrume extends CommandBase {

	@Override
	public String getName() {
		return "brume";
	}

	@Override
	public String getUsage(ICommandSender sender) {
		return "/brume <reload|info>";
	}

	@Override
	public boolean checkPermission(MinecraftServer server, ICommandSender sender) {
		return true;
	}

	@Override
	public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
		if (args.length != 1) throw new WrongUsageException(getUsage(sender));
		if (args[0].equals("reload")) {
			FogProfiles.load();
			sender.sendMessage(new TextComponentString("Reloaded " + FogProfiles.all().size() + " fog profiles. Check the log for errors."));
		} else if (args[0].equals("info")) {
			Minecraft mc = Minecraft.getMinecraft();
			Entity view = mc.getRenderViewEntity();
			// the heights the fog grids sample at: cave biome mods only report their biomes underground
			BlockPos eye = new BlockPos(view.posX, view.posY + view.getEyeHeight(), view.posZ);
			Biome surfaceBiome = mc.world.getBiome(new BlockPos(eye.getX(), 0, eye.getZ()));
			Biome caveBiome = mc.world.getBiome(eye);
			int dimension = mc.world.provider.getDimension();
			FogProfile surface = FogProfiles.get(surfaceBiome, dimension, false);
			FogProfile cave = FogProfiles.get(caveBiome, dimension, true);
			String biomes = surfaceBiome == caveBiome ? "Biome: " + surfaceBiome.getRegistryName()
					: "Surface biome: " + surfaceBiome.getRegistryName() + ", cave biome: " + caveBiome.getRegistryName();
			sender.sendMessage(new TextComponentString(biomes + ", surface fog: " + (surface == null ? "none" : surface.name)
					+ ", cave fog: " + (cave == null ? "none" : cave.name)));
			List<String> held = new ArrayList<>();
			for (FogProfile p : FogProfiles.heldBackByStages(surfaceBiome, dimension, false)) held.add(p.name);
			for (FogProfile p : FogProfiles.heldBackByStages(caveBiome, dimension, true)) held.add(p.name);
			if (!held.isEmpty()) {
				sender.sendMessage(new TextComponentString("Held back by GameStages: " + String.join(", ", held)));
			}
			sender.sendMessage(new TextComponentString("Brume is " + FogRenderer.status() + "; " + FogProfiles.all().size() + " profiles loaded."));
		} else {
			throw new WrongUsageException(getUsage(sender));
		}
	}

	@Override
	public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, @Nullable BlockPos targetPos) {
		return args.length == 1 ? getListOfStringsMatchingLastWord(args, Arrays.asList("reload", "info")) : Collections.emptyList();
	}
}
