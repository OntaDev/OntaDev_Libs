package com.ontadev.libs.multiverse.generator;

import com.ontadev.libs.multiverse.model.BlockPosition;
import com.ontadev.libs.multiverse.model.CuboidRegion;
import com.ontadev.libs.multiverse.schematic.Schematic;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.ChunkGenerator;
import org.jetbrains.annotations.NotNull;

import java.util.Random;

/** Заполняет часть чанка, которая пересекается со схематикой. */
public final class SchematicGenerator extends ChunkGenerator {
    private final Schematic schematic;
    private final CuboidRegion bounds;
    private final BlockData[] palette;

    public SchematicGenerator(Server server, Schematic schematic, BlockPosition minimum) {
        this.schematic = schematic;
        BlockPosition maximum = schematic.getBounds().getMax();
        bounds = new CuboidRegion(minimum, minimum.add(maximum.getX(), maximum.getY(), maximum.getZ()));
        if (minimum.getY() < 0) throw new IllegalArgumentException("Schematic is below world height");
        palette = schematic.getPalette().stream().map(server::createBlockData).toArray(BlockData[]::new);
    }

    @Override
    public @NotNull ChunkData generateChunkData(@NotNull World world, @NotNull Random random,
                                                int chunkX, int chunkZ, @NotNull BiomeGrid biome) {
        validateHeight(world);
        ChunkData chunk = createChunkData(world);
        if (!bounds.intersectsChunk(chunkX, chunkZ)) return chunk;
        BlockPosition min = bounds.getMin();
        BlockPosition max = bounds.getMax();
        int startX = chunkX * 16;
        int startZ = chunkZ * 16;
        for (int x = Math.max(0, min.getX() - startX); x <= Math.min(15, max.getX() - startX); x++) {
            for (int z = Math.max(0, min.getZ() - startZ); z <= Math.min(15, max.getZ() - startZ); z++) {
                for (int y = min.getY(); y <= max.getY(); y++) {
                    int index = schematic.getPaletteIndex(startX + x - min.getX(), y - min.getY(), startZ + z - min.getZ());
                    chunk.setBlock(x, y, z, palette[index]);
                }
            }
        }
        return chunk;
    }

    private void validateHeight(World world) {
        if (bounds.getMax().getY() >= world.getMaxHeight()) {
            throw new IllegalArgumentException("Schematic exceeds world height");
        }
    }

    @Override
    public Location getFixedSpawnLocation(@NotNull World world, @NotNull Random random) {
        validateHeight(world);
        BlockPosition min = bounds.getMin();
        return new Location(world, min.getX() + 0.5, bounds.getMax().getY() + 1.0, min.getZ() + 0.5);
    }
}
