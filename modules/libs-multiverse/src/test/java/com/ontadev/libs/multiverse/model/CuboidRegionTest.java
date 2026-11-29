package com.ontadev.libs.multiverse.model;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CuboidRegionTest {
    @Test
    void normalizesCoordinatesAndIncludesNegativeChunkBoundaries() {
        CuboidRegion region = new CuboidRegion(new BlockPosition(0, 6, -1), new BlockPosition(-17, 5, -16));
        assertEquals(576, region.getVolume());
        assertTrue(region.intersectsChunk(-2, -1));
        assertTrue(region.intersectsChunk(0, -1));
        assertFalse(region.intersectsChunk(-1, 0));
        assertTrue(region.contains(new Location(null, -16.5, 5, -0.1)));
        assertFalse(region.contains(new Location(null, -17.1, 5, -0.1)));
    }

    @Test
    void iterationStopsAtMaximumIntegerCoordinate() {
        BlockPosition edge = new BlockPosition(Integer.MAX_VALUE, 0, Integer.MAX_VALUE);
        List<BlockPosition> positions = new ArrayList<>();
        new CuboidRegion(edge, edge).forEach(positions::add);
        assertEquals(List.of(edge), positions);
    }

    @Test
    void rejectsOverflowingDimensionsAndVolume() {
        BlockPosition origin = new BlockPosition(0, 0, 0);
        assertThrows(ArithmeticException.class,
                () -> new CuboidRegion(origin, new BlockPosition(Integer.MAX_VALUE, 0, 0)));
        assertThrows(ArithmeticException.class,
                () -> new CuboidRegion(origin, new BlockPosition(3_000_000, 3_000_000, 3_000_000)));
    }
}
