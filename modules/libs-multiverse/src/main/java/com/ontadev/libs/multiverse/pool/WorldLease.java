package com.ontadev.libs.multiverse.pool;

import com.ontadev.libs.multiverse.model.WorldInstance;
import org.bukkit.World;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Перед возвратом или удалением арендованного мира выведите игроков. */
public interface WorldLease {
    UUID getId();
    WorldInstance getInstance();
    World getWorld();
    boolean isReleased();
    CompletableFuture<Void> release();
    CompletableFuture<Void> discard();
}
