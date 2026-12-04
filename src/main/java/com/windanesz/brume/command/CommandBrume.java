package com.windanesz.brume.command;

import com.windanesz.brume.fog.FogArea;
import com.windanesz.brume.fog.FogAreaManager;
import com.windanesz.brume.fog.FogProfileFiles;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.common.DimensionManager;
import org.apache.commons.lang3.text.WordUtils;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

// The server half of /brume. Players with Brume type the client command, which hands "area" on to this one.
public class CommandBrume extends CommandBase {

	private static final String AREA_USAGE = "/brume area <add|remove|clear|list|reload>";
	private static final String ADD_USAGE = "/brume area add <name> <profile> <x1> <z1> <x2> <z2> [dimension]";

	@Override
	public String getName() {
		return "brume";
	}

	@Override
	public String getUsage(ICommandSender sender) {
		return AREA_USAGE;
	}

	@Override
	public int getRequiredPermissionLevel() {
		return 2;
	}

	@Override
	public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
		if (args.length < 2 || !args[0].equals("area")) throw new WrongUsageException(AREA_USAGE);
		FogAreaManager manager = FogAreaManager.get(server);
		switch (args[1]) {
			case "add": {
				if (args.length != 8 && args.length != 9) throw new WrongUsageException(ADD_USAGE);
				String profile = args[3];
				if (!FogAreaManager.hasProfile(profile)) {
					throw new CommandException("The server has no enabled fog profile called " + profile
							+ ". Profiles are the file names in the server's config/brume/profiles.");
				}
				Vec3d pos = sender.getPositionVector();
				int x1 = MathHelper.floor(parseDouble(pos.x, args[4], false));
				int z1 = MathHelper.floor(parseDouble(pos.z, args[5], false));
				int x2 = MathHelper.floor(parseDouble(pos.x, args[6], false));
				int z2 = MathHelper.floor(parseDouble(pos.z, args[7], false));
				int dimension = args.length == 9 ? dimension(args[8]) : sender.getEntityWorld().provider.getDimension();
				FogArea area = new FogArea(args[2], profile, dimension, x1, z1, x2, z2);
				boolean replaced = manager.area(area.name) != null;
				manager.add(server, area);
				sender.sendMessage(new TextComponentString((replaced ? "Replaced fog area " : "Added fog area ") + describe(area)));
				break;
			}
			case "remove":
				if (args.length != 3) throw new WrongUsageException("/brume area remove <name>");
				if (!manager.remove(server, args[2])) throw new CommandException("There is no fog area called " + args[2]);
				sender.sendMessage(new TextComponentString("Removed fog area " + args[2]));
				break;
			case "clear": {
				if (args.length > 3) throw new WrongUsageException("/brume area clear [dimension]");
				Integer dimension = args.length == 3 ? dimension(args[2]) : null;
				int removed = manager.removeAll(server, dimension);
				sender.sendMessage(new TextComponentString("Removed " + removed + (removed == 1 ? " fog area" : " fog areas") + (dimension == null ? "" : " in " + dimensionName(dimension))));
				break;
			}
			case "list": {
				if (args.length > 3) throw new WrongUsageException("/brume area list [dimension]");
				Integer dimension = args.length == 3 ? dimension(args[2]) : null;
				List<FogArea> shown = new ArrayList<>();
				for (FogArea area : manager.areas()) {
					if (dimension == null || area.dimension == dimension) shown.add(area);
				}
				String where = dimension == null ? "" : " in " + dimensionName(dimension);
				if (shown.isEmpty()) {
					sender.sendMessage(new TextComponentString("No fog areas" + where));
				} else if (shown.size() == 1) {
					sender.sendMessage(new TextComponentString("1 fog area" + where + ":"));
				} else {
					sender.sendMessage(new TextComponentString(shown.size() + " fog areas" + where + ", the lower one wins where they overlap:"));
				}
				for (FogArea area : shown) {
					String missing = FogAreaManager.hasProfile(area.profile) ? "" : " - the server has no such profile, so it shows nothing";
					sender.sendMessage(new TextComponentString(describe(area) + missing));
				}
				break;
			}
			case "reload":
				if (args.length != 2) throw new WrongUsageException("/brume area reload");
				FogProfileFiles.Problems problems = FogAreaManager.loadProfiles();
				manager.syncAll(server);
				sender.sendMessage(new TextComponentString("Reloaded the server's " + FogAreaManager.profileNames().size()
						+ " fog profiles with " + problems.summary() + " and sent the areas' profiles to every player"
						+ (problems.any() ? ". Check the server log for details." : ".")));
				break;
			default:
				throw new WrongUsageException(AREA_USAGE);
		}
	}

	private static String describe(FogArea area) {
		return area.name + ": " + area.profile + " fog, x " + area.minX + " to " + area.maxX + ", z " + area.minZ + " to " + area.maxZ
				+ ", " + dimensionName(area.dimension);
	}

	// "The Nether (-1)"; registry names are lower case with underscores
	private static String dimensionName(int dimension) {
		if (!DimensionManager.isDimensionRegistered(dimension)) return "dimension " + dimension;
		String name = DimensionManager.getProviderType(dimension).getName().replace('_', ' ');
		return WordUtils.capitalize(name) + " (" + dimension + ")";
	}

	private static int dimension(String arg) throws CommandException {
		int dimension = parseInt(arg);
		if (!DimensionManager.isDimensionRegistered(dimension)) throw new CommandException("There is no dimension " + dimension);
		return dimension;
	}

	@Override
	public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, @Nullable BlockPos targetPos) {
		if (args.length == 1) return getListOfStringsMatchingLastWord(args, "area");
		if (!args[0].equals("area")) return Collections.emptyList();
		if (args.length == 2) return getListOfStringsMatchingLastWord(args, Arrays.asList("add", "remove", "clear", "list", "reload"));
		List<String> names = new ArrayList<>();
		for (FogArea area : FogAreaManager.get(server).areas()) names.add(area.name);
		switch (args[1]) {
			case "add":
				if (args.length == 3) return getListOfStringsMatchingLastWord(args, names);
				if (args.length == 4) return getListOfStringsMatchingLastWord(args, FogAreaManager.profileNames());
				if (args.length >= 5 && args.length <= 8) return getTabCompletionCoordinateXZ(args, args.length <= 6 ? 4 : 6, targetPos);
				if (args.length == 9) return getListOfStringsMatchingLastWord(args, dimensionIds());
				return Collections.emptyList();
			case "remove":
				return args.length == 3 ? getListOfStringsMatchingLastWord(args, names) : Collections.<String>emptyList();
			case "clear":
			case "list":
				return args.length == 3 ? getListOfStringsMatchingLastWord(args, dimensionIds()) : Collections.<String>emptyList();
			default:
				return Collections.emptyList();
		}
	}

	private static List<String> dimensionIds() {
		List<String> ids = new ArrayList<>();
		for (Integer id : DimensionManager.getStaticDimensionIDs()) ids.add(String.valueOf(id));
		return ids;
	}
}
