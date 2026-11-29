package com.ontadev.libs.multiverse.model;

import lombok.Value;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

/** Целочисленные координаты блока, независимые от мира. */
@Value
public class BlockPosition {
    int x;
    int y;
    int z;

    public static BlockPosition from(Block block) {
        return new BlockPosition(block.getX(), block.getY(), block.getZ());
    }

    public BlockPosition add(int x, int y, int z) {
        return new BlockPosition(Math.addExact(this.x, x), Math.addExact(this.y, y), Math.addExact(this.z, z));
    }

    public Location toLocation(World world) {
        return new Location(world, x, y, z);
    }
}
