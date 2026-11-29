package com.ontadev.libs.multiverse.service;

import com.ontadev.libs.multiverse.model.CuboidRegion;
import com.ontadev.libs.multiverse.model.WorldInstance;
import com.ontadev.libs.multiverse.model.WorldSettings;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Вызывайте операции из основного потока Bukkit, кроме методов с явной поддержкой фонового вызова. */
public interface WorldService {
    /** Вызов из любого потока. Future завершается, когда мир переходит в READY. */
    CompletableFuture<WorldInstance> create(Plugin owner, WorldSettings settings);
    CompletableFuture<WorldInstance> load(WorldInstance instance);
    CompletableFuture<Void> unload(WorldInstance instance, boolean save);
    CompletableFuture<Void> delete(WorldInstance instance);

    /** Закрывает пулы владельца и удаляет его временные миры. */
    CompletableFuture<Void> deleteAll(Plugin owner);

    /** Удаляет временный мир и создаёт новый экземпляр с теми же настройками. */
    CompletableFuture<WorldInstance> recreate(WorldInstance instance);

    /** Загружает чанки региона порциями, без установки тикетов удержания. */
    CompletableFuture<Void> preload(WorldInstance instance, CuboidRegion region);
    Optional<WorldInstance> get(UUID id);
    Optional<WorldInstance> get(String name);
    Optional<WorldInstance> get(World world);
    Collection<WorldInstance> getWorlds(Plugin owner);
}
