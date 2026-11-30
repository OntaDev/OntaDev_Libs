package com.ontadev.libs.multiverse.model;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CuboidRegionTest {
    @Test
    void calculatesVolumeIncludingBothCorners() {
        BlockPosition minimum = new BlockPosition(-17, 5, -16);
        BlockPosition maximum = new BlockPosition(0, 6, -1);

        CuboidRegion region = new CuboidRegion(maximum, minimum);

        assertEquals(minimum, region.getMin());
        assertEquals(maximum, region.getMax());
        assertEquals(18L * 2 * 16, region.getVolume());
    }

    @Test
    void findsIntersectingChunksAcrossNegativeCoordinates() {
        CuboidRegion region = new CuboidRegion(
                new BlockPosition(-17, 5, -16),
                new BlockPosition(0, 6, -1)
        );

        assertTrue(region.intersectsChunk(-2, -1));
        assertTrue(region.intersectsChunk(0, -1));
        assertFalse(region.intersectsChunk(-1, 0));
    }

    @Test
    void roundsNegativeLocationsDownToBlockCoordinates() {
        CuboidRegion region = new CuboidRegion(
                new BlockPosition(-17, 5, -16),
                new BlockPosition(0, 6, -1)
        );
        Location inside = new Location(null, -16.5, 5, -0.1);
        Location outside = new Location(null, -17.1, 5, -0.1);

        assertTrue(region.contains(inside));
        assertFalse(region.contains(outside));
    }

    @Test
    void visitsSingleBlockAtMaxCoordinateExactlyOnce() {
        BlockPosition block = new BlockPosition(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        CuboidRegion region = new CuboidRegion(block, block);
        List<BlockPosition> visitedBlocks = new ArrayList<>();

        region.forEach(position -> {
            assertTrue(visitedBlocks.isEmpty(), "A single-block region must not visit a second block");
            visitedBlocks.add(position);
        });

        assertEquals(List.of(block), visitedBlocks);
    }

    @Test
    void rejectsWidthLargerThanAnInt() {
        BlockPosition minimum = new BlockPosition(0, 0, 0);
        BlockPosition maximum = new BlockPosition(Integer.MAX_VALUE, 0, 0);

        assertThrows(ArithmeticException.class, () -> new CuboidRegion(minimum, maximum));
    }

    @Test
    void rejectsVolumeLargerThanALong() {
        BlockPosition minimum = new BlockPosition(0, 0, 0);
        BlockPosition maximum = new BlockPosition(3_000_000, 3_000_000, 3_000_000);

        assertThrows(ArithmeticException.class, () -> new CuboidRegion(minimum, maximum));
    }
}
