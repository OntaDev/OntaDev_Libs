package com.ontadev.libs.multiverse.model;

import lombok.Getter;
import org.bukkit.Location;

import java.util.function.Consumer;

/** Прямоугольный регион, включающий оба крайних блока. */
@Getter
public final class CuboidRegion {
    private final BlockPosition min;
    private final BlockPosition max;
    private final long volume;

    public CuboidRegion(BlockPosition first, BlockPosition second) {
        min = new BlockPosition(Math.min(first.getX(), second.getX()),
                Math.min(first.getY(), second.getY()), Math.min(first.getZ(), second.getZ()));
        max = new BlockPosition(Math.max(first.getX(), second.getX()),
                Math.max(first.getY(), second.getY()), Math.max(first.getZ(), second.getZ()));
        volume = Math.multiplyExact((long) getWidth() * getHeight(), getLength());
    }

    public int getWidth() { return size(min.getX(), max.getX()); }
    public int getHeight() { return size(min.getY(), max.getY()); }
    public int getLength() { return size(min.getZ(), max.getZ()); }

    private static int size(int min, int max) {
        return Math.toIntExact((long) max - min + 1);
    }

    public boolean contains(int x, int y, int z) {
        return x >= min.getX() && x <= max.getX()
                && y >= min.getY() && y <= max.getY()
                && z >= min.getZ() && z <= max.getZ();
    }

    public boolean contains(BlockPosition position) {
        return contains(position.getX(), position.getY(), position.getZ());
    }

    /** Проверяет только координаты блока. */
    public boolean contains(Location location) {
        return contains(location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public boolean intersectsChunk(int chunkX, int chunkZ) {
        return chunkX >= Math.floorDiv(min.getX(), 16) && chunkX <= Math.floorDiv(max.getX(), 16)
                && chunkZ >= Math.floorDiv(min.getZ(), 16) && chunkZ <= Math.floorDiv(max.getZ(), 16);
    }

    public void forEach(Consumer<BlockPosition> consumer) {
        for (long x = min.getX(); x <= max.getX(); x++) {
            for (long y = min.getY(); y <= max.getY(); y++) {
                for (long z = min.getZ(); z <= max.getZ(); z++) {
                    consumer.accept(new BlockPosition((int) x, (int) y, (int) z));
                }
            }
        }
    }
}
