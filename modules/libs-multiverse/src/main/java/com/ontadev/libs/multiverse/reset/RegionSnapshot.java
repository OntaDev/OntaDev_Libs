package com.ontadev.libs.multiverse.reset;

import com.ontadev.libs.multiverse.model.CuboidRegion;
import lombok.Getter;

import java.util.List;
import java.util.Objects;

/** Снимок состояний блоков региона, включая воздух. NBT блоков в снимок не входит. */
public final class RegionSnapshot {
    @Getter private final CuboidRegion region;
    private final List<String> palette;
    private final int[] blocks;

    public RegionSnapshot(CuboidRegion region, List<String> palette, int[] blocks) {
        this.region = Objects.requireNonNull(region);
        if (region.getVolume() != blocks.length) throw new IllegalArgumentException("Invalid snapshot size");
        this.palette = List.copyOf(palette);
        this.blocks = blocks.clone();
        for (int index : this.blocks) {
            if (index < 0 || index >= this.palette.size()) throw new IllegalArgumentException("Invalid palette index");
        }
    }

    public String getBlockState(int x, int y, int z) {
        if (!region.contains(x, y, z)) throw new IndexOutOfBoundsException("Outside snapshot");
        int relativeX = x - region.getMin().getX();
        int relativeY = y - region.getMin().getY();
        int relativeZ = z - region.getMin().getZ();
        return palette.get(blocks[(relativeY * region.getLength() + relativeZ) * region.getWidth() + relativeX]);
    }

    public long getEstimatedMemoryUsage() {
        return 4L * blocks.length + palette.stream().mapToLong(state -> 64L + 2L * state.length()).sum();
    }
}
