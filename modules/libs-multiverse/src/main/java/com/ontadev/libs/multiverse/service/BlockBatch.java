package com.ontadev.libs.multiverse.service;

import com.ontadev.libs.multiverse.model.BlockPosition;
import com.ontadev.libs.multiverse.model.CuboidRegion;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

final class BlockBatch<T> {
    final CompletableFuture<T> result = new CompletableFuture<>();
    private final CuboidRegion region;
    private final BiConsumer<Integer, Block> work;
    private final Supplier<T> finish;
    private int cursor;

    BlockBatch(CuboidRegion region, BiConsumer<Integer, Block> work, Supplier<T> finish) {
        this.region = region;
        this.work = work;
        this.finish = finish;
    }

    boolean step(World world) {
        BlockPosition minimum = region.getMin();
        int x = minimum.getX() + cursor % region.getWidth();
        int y = minimum.getY() + cursor / region.getWidth() / region.getLength();
        int z = minimum.getZ() + cursor / region.getWidth() % region.getLength();
        work.accept(cursor, world.getBlockAt(x, y, z));
        return ++cursor == region.getVolume();
    }

    void complete() {
        result.complete(finish.get());
    }
}
