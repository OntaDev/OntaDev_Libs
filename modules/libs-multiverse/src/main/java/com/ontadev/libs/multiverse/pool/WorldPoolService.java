package com.ontadev.libs.multiverse.pool;

import org.bukkit.plugin.Plugin;

import java.util.Collection;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Реестр пулов плагинов. Вызывать из основного потока Bukkit. */
public interface WorldPoolService {
    WorldPool create(Plugin owner, WorldPoolSettings settings);
    Optional<WorldPool> get(Plugin owner, String id);
    Collection<WorldPool> getPools(Plugin owner);
    CompletableFuture<Void> delete(Plugin owner, String id);
    CompletableFuture<Void> deleteAll(Plugin owner);
}
