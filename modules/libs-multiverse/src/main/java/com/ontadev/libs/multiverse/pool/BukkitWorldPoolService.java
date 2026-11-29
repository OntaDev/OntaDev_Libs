package com.ontadev.libs.multiverse.pool;

import com.ontadev.libs.multiverse.service.BukkitWorldService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Обновляет все пулы одной задачей Bukkit за тик. */
public final class BukkitWorldPoolService implements WorldPoolService, Listener, AutoCloseable {
    private final Plugin host;
    private final BukkitWorldService worlds;
    private final Map<Plugin, Map<String, BukkitWorldPool>> pools = new IdentityHashMap<>();
    private final BukkitTask timer;
    private boolean closed;

    public BukkitWorldPoolService(Plugin host, BukkitWorldService worlds) {
        this.host = host;
        this.worlds = worlds;
        checkThread();
        timer = host.getServer().getScheduler().runTaskTimer(host, this::tick, 1, 1);
        host.getServer().getPluginManager().registerEvents(this, host);
    }

    void checkThread() {
        if (!host.getServer().isPrimaryThread()) throw new IllegalStateException("World pools require the main thread");
    }

    @Override
    public WorldPool create(Plugin owner, WorldPoolSettings settings) {
        checkThread();
        if (closed) throw new IllegalStateException("World pool service closed");
        worlds.checkOwnerActive(owner);
        var owned = pools.computeIfAbsent(owner, key -> new HashMap<>());
        if (owned.containsKey(settings.getId())) throw new IllegalArgumentException("Duplicate pool id");
        var pool = new BukkitWorldPool(this, worlds, owner, settings);
        owned.put(settings.getId(), pool);
        return pool;
    }

    @Override
    public Optional<WorldPool> get(Plugin owner, String id) {
        checkThread();
        return Optional.ofNullable(pools.getOrDefault(owner, Map.of()).get(id));
    }

    @Override
    public Collection<WorldPool> getPools(Plugin owner) {
        checkThread();
        return List.copyOf(pools.getOrDefault(owner, Map.of()).values());
    }

    @Override
    public CompletableFuture<Void> delete(Plugin owner, String id) {
        return get(owner, id).map(WorldPool::shutdown).orElseGet(() -> CompletableFuture.completedFuture(null));
    }

    @Override
    public CompletableFuture<Void> deleteAll(Plugin owner) {
        return CompletableFuture.allOf(getPools(owner).stream().map(WorldPool::shutdown).toArray(CompletableFuture[]::new));
    }

    private void tick() {
        for (Plugin owner : List.copyOf(pools.keySet())) {
            var owned = pools.get(owner);
            if (owned == null) continue;
            for (var pool : List.copyOf(owned.values())) {
                pool.tick();
                if (pool.isTerminated()) owned.remove(pool.getId(), pool);
            }
            if (owned.isEmpty()) pools.remove(owner, owned);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onOwnerDisable(PluginDisableEvent event) {
        if (event.getPlugin() == host) close();
        else {
            var owned = pools.remove(event.getPlugin());
            if (owned != null) owned.values().forEach(BukkitWorldPool::abort);
        }
    }

    @Override
    public void close() {
        checkThread();
        if (closed) return;
        closed = true;
        timer.cancel();
        HandlerList.unregisterAll(this);
        var owned = List.copyOf(pools.values());
        pools.clear();
        owned.forEach(group -> group.values().forEach(BukkitWorldPool::abort));
    }
}
