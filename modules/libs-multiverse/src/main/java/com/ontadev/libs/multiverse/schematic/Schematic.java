package com.ontadev.libs.multiverse.schematic;

import com.ontadev.libs.multiverse.model.BlockPosition;
import com.ontadev.libs.multiverse.model.CuboidRegion;
import lombok.Getter;
import org.bukkit.Location;

import java.util.List;
import java.util.Optional;

/** Локальные координаты схематики отсчитываются от её минимального угла. */
public final class Schematic {
    @Getter private final int dataVersion;
    @Getter private final BlockPosition origin;
    @Getter private final CuboidRegion bounds;
    private final List<String> palette;
    private final int[] blocks;

    Schematic(int dataVersion, BlockPosition origin, int width, int height, int length,
              List<String> palette, int[] blocks) {
        this.dataVersion = dataVersion;
        this.origin = origin;
        bounds = new CuboidRegion(new BlockPosition(0, 0, 0), new BlockPosition(width - 1, height - 1, length - 1));
        this.palette = List.copyOf(palette);
        this.blocks = blocks;
    }

    public String getBlockState(int x, int y, int z) {
        return palette.get(getPaletteIndex(x, y, z));
    }

    public int getPaletteIndex(int x, int y, int z) {
        if (!bounds.contains(x, y, z)) throw new IndexOutOfBoundsException("Outside schematic");
        return blocks[(y * bounds.getLength() + z) * bounds.getWidth() + x];
    }

    public List<String> getPalette() {
        return palette;
    }

    /** Возвращает локальные координаты блока. Пустой результат означает другой мир или выход за границы. */
    public Optional<BlockPosition> toLocal(Location location, Location minimum) {
        if (location.getWorld() == null || !location.getWorld().equals(minimum.getWorld())) return Optional.empty();
        long x = (long) location.getBlockX() - minimum.getBlockX();
        long y = (long) location.getBlockY() - minimum.getBlockY();
        long z = (long) location.getBlockZ() - minimum.getBlockZ();
        if (x < 0 || x >= bounds.getWidth() || y < 0 || y >= bounds.getHeight()
                || z < 0 || z >= bounds.getLength()) return Optional.empty();
        return Optional.of(new BlockPosition((int) x, (int) y, (int) z));
    }

    /** Переводит локальные координаты блока в координаты мира. */
    public Location toWorld(BlockPosition local, Location minimum) {
        if (!bounds.contains(local)) throw new IllegalArgumentException("Outside schematic");
        return new BlockPosition(minimum.getBlockX(), minimum.getBlockY(), minimum.getBlockZ())
                .add(local.getX(), local.getY(), local.getZ()).toLocation(minimum.getWorld());
    }

    /** Вычисляет минимальный угол по точке вставки и смещению из файла. */
    public Location minimumAt(Location anchor) {
        return new BlockPosition(anchor.getBlockX(), anchor.getBlockY(), anchor.getBlockZ())
                .add(origin.getX(), origin.getY(), origin.getZ()).toLocation(anchor.getWorld());
    }

    long estimatedBytes() {
        return 4L * blocks.length + palette.stream().mapToLong(state -> 64L + 2L * state.length()).sum();
    }
}
