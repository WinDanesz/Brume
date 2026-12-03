package com.windanesz.brume.fog;

import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fml.common.network.ByteBufUtils;

// A rectangle of columns, top to bottom, that shows one profile whatever the biome
public final class FogArea {

	public final String name;
	public final String profile;
	public final int dimension;
	// inclusive block coordinates
	public final int minX, minZ, maxX, maxZ;

	public FogArea(String name, String profile, int dimension, int x1, int z1, int x2, int z2) {
		this.name = name;
		this.profile = profile;
		this.dimension = dimension;
		minX = Math.min(x1, x2);
		minZ = Math.min(z1, z2);
		maxX = Math.max(x1, x2);
		maxZ = Math.max(z1, z2);
	}

	public boolean contains(int dimension, int x, int z) {
		return dimension == this.dimension && x >= minX && x <= maxX && z >= minZ && z <= maxZ;
	}

	public String describe() {
		return name + ": " + profile + " in dimension " + dimension + " from " + minX + " " + minZ + " to " + maxX + " " + maxZ;
	}

	public NBTTagCompound toNBT() {
		NBTTagCompound tag = new NBTTagCompound();
		tag.setString("name", name);
		tag.setString("profile", profile);
		tag.setInteger("dimension", dimension);
		tag.setIntArray("bounds", new int[]{minX, minZ, maxX, maxZ});
		return tag;
	}

	public static FogArea fromNBT(NBTTagCompound tag) {
		int[] b = tag.getIntArray("bounds");
		if (b.length != 4) b = new int[4];
		return new FogArea(tag.getString("name"), tag.getString("profile"), tag.getInteger("dimension"), b[0], b[1], b[2], b[3]);
	}

	public void toBytes(ByteBuf buf) {
		ByteBufUtils.writeUTF8String(buf, name);
		ByteBufUtils.writeUTF8String(buf, profile);
		buf.writeInt(dimension);
		buf.writeInt(minX);
		buf.writeInt(minZ);
		buf.writeInt(maxX);
		buf.writeInt(maxZ);
	}

	public static FogArea fromBytes(ByteBuf buf) {
		return new FogArea(ByteBufUtils.readUTF8String(buf), ByteBufUtils.readUTF8String(buf), buf.readInt(),
				buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt());
	}
}
