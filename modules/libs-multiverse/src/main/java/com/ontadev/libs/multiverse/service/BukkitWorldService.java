package com.ontadev.libs.multiverse.service;

import com.ontadev.libs.multiverse.generator.SchematicGenerator;
import com.ontadev.libs.multiverse.generator.VoidGenerator;
import com.ontadev.libs.multiverse.model.BlockPosition;
import com.ontadev.libs.multiverse.model.CuboidRegion;
import com.ontadev.libs.multiverse.model.WorldInstance;
import com.ontadev.libs.multiverse.model.WorldSettings;
import com.ontadev.libs.multiverse.model.WorldState;
import com.ontadev.libs.multiverse.pool.WorldPoolService;
import com.ontadev.libs.multiverse.reset.RegionSnapshot;
import com.ontadev.libs.multiverse.reset.ResetContext;
import com.ontadev.libs.multiverse.reset.ResetPlan;
import com.ontadev.libs.multiverse.reset.WorldResetService;
import com.ontadev.libs.multiverse.schematic.Schematic;
import com.ontadev.libs.multiverse.storage.WorldStorage;
import com.ontadev.libs.util.MainThreadExecutor;
import lombok.Getter;
import org.bukkit.Chunk;
import org.bukkit.GameRule;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.plugin.Plugin;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class BukkitWorldService implements WorldService, WorldResetService, AutoCloseable, Listener {
    private static final int MAX_PENDING_CHUNKS = 2;
    private static final int MAX_PRELOAD_CHUNKS = 4096;
    private static final int MAX_PRELOAD_JOBS = 32;
    private static final int MAX_BLOCKS_PER_TICK = 4096;
    private static final long MAX_BLOCK_NANOS_PER_TICK = 2_000_000;
    private static final int MAX_REGION_BLOCKS = 4 * 1024 * 1024;
    private static final int MAX_BLOCK_JOBS = 16;
    private final Map<ManagedWorld, BlockBatch<?>> blockBatches = new LinkedHashMap<>();
    private final Map<ManagedWorld, CompletableFuture<Void>> resets = new HashMap<>();
    private BukkitTask blockTask;
    private final Map<ManagedWorld, Preload> preloads = new LinkedHashMap<>();
    private final List<PendingChunk> pendingChunks = new ArrayList<>();
    private BukkitTask preloadTask;
    private final Plugin host;
    private final Server server;
    private final WorldStorage storage;
    private final MainThreadExecutor mainThread;
    private final Map<Plugin, CompletableFuture<Void>> ownerCleanups = new ConcurrentHashMap<>();
    private WorldPoolService poolService;
    private final Set<CompletableFuture<WorldInstance>> creations = ConcurrentHashMap.newKeySet();
    private final Map<UUID, ManagedWorld> worlds = new LinkedHashMap<>();
    private final Map<String, ManagedWorld> names = new HashMap<>();
    private final Map<ManagedWorld, CompletableFuture<Void>> deletions = new HashMap<>();
    private final ThreadPoolExecutor disk = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), runnable -> {
                Thread thread = new Thread(runnable, "OntaDev-WorldStorage");
                thread.setDaemon(true);
                return thread;
            });
    private volatile boolean closed;

    public BukkitWorldService(Plugin host) {
        this.host = Objects.requireNonNull(host);
        server = host.getServer();
        mainThread = new MainThreadExecutor(host);
        try {
            storage = new WorldStorage(server.getWorldContainer().toPath());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** Подключает реестр пулов для очистки миров владельца. */
    public void registerPoolService(WorldPoolService poolService) {
        checkReady();
        if (this.poolService != null) throw new IllegalStateException("World pool service already registered");
        this.poolService = Objects.requireNonNull(poolService);
    }

    /** Проверяет, можно ли создавать ресурсы для владельца. */
    public void checkOwnerActive(Plugin owner) {
        checkReady();
        if (!Objects.requireNonNull(owner).isEnabled()) throw new IllegalStateException("Owner is disabled");
        if (ownerCleanups.containsKey(owner)) throw new IllegalStateException("Owner world cleanup is in progress");
    }

    /** Подключает очистку временных миров при запуске сервера и отключении плагина-владельца. */
    public void registerLifecycle() {
        checkReady();
        server.getPluginManager().registerEvents(this, host);
    }

    @EventHandler
    public void onServerLoad(ServerLoadEvent event) {
        if (event.getType() != ServerLoadEvent.LoadType.STARTUP || closed) return;
        try {
            disk.execute(() -> {
                try {
                    Map<String, UUID> candidates = storage.findTemporary();
                    mainThread.execute(() -> cleanOrphans(candidates));
                } catch (IOException | RuntimeException failure) {
                    host.getLogger().warning("Could not scan temporary worlds: " + failure.getMessage());
                }
            });
        } catch (RuntimeException failure) {
            host.getLogger().warning("Could not schedule world cleanup: " + failure.getMessage());
        }
    }

    private void cleanOrphans(Map<String, UUID> candidates) {
        if (closed) return;
        for (Map.Entry<String, UUID> entry : candidates.entrySet()) {
            String name = entry.getKey();
            UUID id = entry.getValue();
            if (names.containsKey(key(name)) || server.getWorld(name) != null) continue;
            try {
                if (!name.equals(".ontadev-delete-" + id)) storage.detachTemporary(name, id);
                disk.execute(() -> {
                    try {
                        storage.deleteDetached(id);
                    } catch (IOException | RuntimeException failure) {
                        host.getLogger().warning("Could not remove temporary world " + name + ": " + failure.getMessage());
                    }
                });
            } catch (IOException | RuntimeException failure) {
                host.getLogger().warning("Could not isolate temporary world " + name + ": " + failure.getMessage());
            }
        }
    }

    @EventHandler
    public void onOwnerDisable(PluginDisableEvent event) {
        if (closed || event.getPlugin() == host) return;
        for (ManagedWorld instance : List.copyOf(worlds.values())) {
            if (instance.owner != event.getPlugin()) continue;
            if (instance.creation != null) {
                instance.creation.completeExceptionally(new IllegalStateException("Owner is disabled"));
                cancelPreload(instance, "World owner disabled");
                continue;
            }
            cancelPreload(instance, "World owner disabled");
            cancelWorldWork(instance, "World owner disabled");
            if (instance.state == WorldState.IN_USE) instance.state = WorldState.READY;
            if (instance.settings.isTemporary() && instance.state != WorldState.DELETING) {
                cleanupDisabledWorld(instance);
            }
        }
    }

    private void cleanupDisabledWorld(ManagedWorld instance) {
        if (pendingChunks.stream().anyMatch(chunk -> chunk.job.world == instance)) {
            instance.cleanupAfterPreload = true;
            return;
        }
        instance.cleanupAfterPreload = false;
        delete(instance).exceptionally(failure -> {
            host.getLogger().warning("Could not clean temporary world " + instance.getName() + ": " + failure.getMessage());
            return null;
        });
    }

    /** Переводит готовый мир в IN_USE. */
    public void markLeased(WorldInstance instance) {
        checkReady();
        ManagedWorld managed = requireManaged(instance);
        requireState(managed, WorldState.READY);
        managed.state = WorldState.IN_USE;
    }

    /** Возвращает арендованный мир в READY перед удалением или повторной выдачей. */
    public void returnFromLease(WorldInstance instance) {
        checkReady();
        ManagedWorld managed = requireManaged(instance);
        requireState(managed, WorldState.IN_USE);
        managed.state = WorldState.READY;
    }

    @Override
    public CompletableFuture<RegionSnapshot> snapshot(WorldInstance instance, CuboidRegion region) {
        try {
            checkReady();
            ManagedWorld managed = requireManaged(instance);
            requireState(managed, WorldState.READY, WorldState.IN_USE);
            checkBatchRegion(managed, region);
            checkBlockQueue(managed);
            var indices = new HashMap<String, Integer>();
            var palette = new ArrayList<String>();
            var blocks = new int[(int) region.getVolume()];
            return queueBatch(managed, new BlockBatch<>(region, (index, block) -> {
                String state = block.getBlockData().getAsString();
                blocks[index] = indices.computeIfAbsent(state, key -> {
                    palette.add(key);
                    return palette.size() - 1;
                });
            }, () -> new RegionSnapshot(region, palette, blocks)));
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    @Override
    public CompletableFuture<Void> restore(WorldInstance instance, RegionSnapshot snapshot) {
        return reset(instance, ResetPlan.builder().region(snapshot).build());
    }

    @Override
    public CompletableFuture<Void> restore(WorldInstance instance, Schematic schematic, CuboidRegion region,
                                           BlockPosition offset) {
        return reset(instance, ResetPlan.builder().customAsync(context -> {
            BlockPosition max = schematic.getBounds().getMax();
            CuboidRegion placement = new CuboidRegion(offset, offset.add(max.getX(), max.getY(), max.getZ()));
            if (!placement.contains(region.getMin()) || !placement.contains(region.getMax())) {
                throw new IllegalArgumentException("Restore region is outside the schematic");
            }
            return writeRegion(requireManaged(context.getInstance()), region, block -> schematic.getBlockState(
                    block.getX() - offset.getX(), block.getY() - offset.getY(), block.getZ() - offset.getZ()));
        }).build());
    }

    @Override
    public CompletableFuture<Void> reset(WorldInstance instance, ResetPlan plan) {
        return reset(instance, plan, WorldState.READY);
    }

    /** Применяет план восстановления к арендованному миру. */
    public CompletableFuture<Void> resetLeased(WorldInstance instance, ResetPlan plan) {
        return reset(instance, plan, WorldState.IN_USE);
    }

    private CompletableFuture<Void> reset(WorldInstance instance, ResetPlan plan, WorldState expectedState) {
        try {
            checkReady();
            ManagedWorld managed = requireManaged(instance);
            requireState(managed, expectedState);
            checkResetWorld(managed);
            Objects.requireNonNull(plan);
            if (blockBatches.containsKey(managed) || resets.size() >= MAX_BLOCK_JOBS) {
                throw new IllegalStateException("Cannot queue world reset");
            }
            managed.state = WorldState.RESETTING;
            CompletableFuture<Void> result = new CompletableFuture<>();
            resets.put(managed, result);
            cancelPreload(managed, "World is resetting");
            runResetActions(managed, plan, 0, result);
            return result.thenApply(ignored -> null);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private void runResetActions(ManagedWorld managed, ResetPlan plan, int index, CompletableFuture<Void> result) {
        if (resets.get(managed) != result) return;
        try {
            checkResetWorld(managed);
            if (blockBatches.containsKey(managed)) {
                throw new IllegalStateException("Reset action completed before its block operation");
            }
            if (index == plan.getActions().size()) {
                finishReset(managed, result, null);
                return;
            }
            ResetContext context = new ResetContext() {
                @Override
                public WorldInstance getInstance() {
                    return managed;
                }

                @Override
                public World getWorld() {
                    checkThread();
                    if (resets.get(managed) != result) throw new IllegalStateException("Reset has ended");
                    return managed.requireWorld();
                }

                @Override
                public CompletableFuture<Void> restore(RegionSnapshot snapshot) {
                    getWorld();
                    return writeRegion(managed, snapshot.getRegion(),
                            block -> snapshot.getBlockState(block.getX(), block.getY(), block.getZ()));
                }
            };
            plan.getActions().get(index).reset(context).whenComplete((ignored, failure) -> {
                Runnable continuation = () -> {
                    if (failure != null) finishReset(managed, result, failure);
                    else runResetActions(managed, plan, index + 1, result);
                };
                dispatch(result, continuation);
            });
        } catch (RuntimeException failure) {
            finishReset(managed, result, failure);
        }
    }

    private void finishReset(ManagedWorld managed, CompletableFuture<Void> result, Throwable failure) {
        if (!resets.remove(managed, result)) return;
        managed.state = failure == null ? WorldState.READY : WorldState.FAILED;
        if (failure == null) result.complete(null);
        else {
            cancelBlockBatch(managed, failure);
            result.completeExceptionally(failure);
        }
    }

    private CompletableFuture<Void> writeRegion(ManagedWorld managed, CuboidRegion region, Function<Block, String> state) {
        checkBatchRegion(managed, region);
        var palette = new HashMap<String, BlockData>();
        return queueBatch(managed, new BlockBatch<>(region, (index, block) -> {
            String target = state.apply(block);
            BlockData data = palette.computeIfAbsent(target, server::createBlockData);
            if (!data.equals(block.getBlockData())) block.setBlockData(data, false);
        }, () -> null));
    }

    private <T> CompletableFuture<T> queueBatch(ManagedWorld managed, BlockBatch<T> batch) {
        checkBlockQueue(managed);
        if (blockTask == null) blockTask = server.getScheduler().runTaskTimer(host, this::tickBlocks, 1, 1);
        blockBatches.put(managed, batch);
        return batch.result.thenApply(value -> value);
    }

    private void checkBlockQueue(ManagedWorld managed) {
        if (blockBatches.containsKey(managed) || blockBatches.size() >= MAX_BLOCK_JOBS) {
            throw new IllegalStateException("Cannot queue block operation");
        }
    }

    private void tickBlocks() {
        long started = System.nanoTime();
        for (int count = 0; count < MAX_BLOCKS_PER_TICK && !blockBatches.isEmpty(); count++) {
            if (count > 0 && System.nanoTime() - started >= MAX_BLOCK_NANOS_PER_TICK) break;
            var entry = blockBatches.entrySet().iterator().next();
            ManagedWorld managed = entry.getKey();
            BlockBatch<?> batch = entry.getValue();
            try {
                if (managed.state == WorldState.RESETTING) checkResetWorld(managed);
                else checkBlockWorld(managed);
                boolean done = batch.step(managed.requireWorld());
                if (!blockBatches.remove(managed, batch)) continue;
                if (done) batch.complete();
                else blockBatches.put(managed, batch);
            } catch (RuntimeException failure) {
                blockBatches.remove(managed, batch);
                batch.result.completeExceptionally(failure);
            }
        }
        stopIdleBlockTask();
    }

    private void stopIdleBlockTask() {
        if (blockBatches.isEmpty() && blockTask != null) {
            blockTask.cancel();
            blockTask = null;
        }
    }

    private void cancelBlockBatch(ManagedWorld managed, Throwable failure) {
        BlockBatch<?> batch = blockBatches.remove(managed);
        if (batch != null) batch.result.completeExceptionally(failure);
        stopIdleBlockTask();
    }

    private void cancelWorldWork(ManagedWorld managed, String reason) {
        var failure = new IllegalStateException(reason);
        var reset = resets.get(managed);
        if (reset != null) finishReset(managed, reset, failure);
        else cancelBlockBatch(managed, failure);
    }

    private void checkBatchRegion(ManagedWorld managed, CuboidRegion region) {
        checkBlockWorld(managed);
        if (region.getVolume() > MAX_REGION_BLOCKS || region.getMin().getY() < 0
                || region.getMax().getY() >= managed.requireWorld().getMaxHeight()) {
            throw new IllegalArgumentException("Region exceeds size or world height limits");
        }
    }

    private void checkBlockWorld(ManagedWorld managed) {
        World world = managed.requireWorld();
        if (!managed.owner.isEnabled() || server.getWorld(world.getUID()) != world) {
            throw new IllegalStateException("World is no longer available");
        }
    }

    private void checkResetWorld(ManagedWorld managed) {
        checkBlockWorld(managed);
        if (!managed.requireWorld().getPlayers().isEmpty()) {
            throw new IllegalStateException("Reset requires a world without players");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onResetTeleport(PlayerTeleportEvent event) {
        var target = event.getTo();
        if (target == null || target.getWorld() == null) return;
        ManagedWorld managed = names.get(key(target.getWorld().getName()));
        if (managed != null && managed.world == target.getWorld() && managed.state == WorldState.RESETTING) {
            event.setCancelled(true);
        }
    }

    @Override
    public CompletableFuture<Void> preload(WorldInstance instance, CuboidRegion region) {
        try {
            checkReady();
            ManagedWorld managed = requireManaged(instance);
            requireState(managed, WorldState.READY, WorldState.IN_USE);
            return enqueuePreload(new Preload(managed, Objects.requireNonNull(region))).thenApply(ignored -> null);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private CompletableFuture<Void> enqueuePreload(Preload job) {
        if (!job.world.owner.isEnabled() || preloads.containsKey(job.world) || preloads.size() >= MAX_PRELOAD_JOBS) {
            throw new IllegalStateException("Cannot queue chunk preloading");
        }
        if (preloadTask == null) preloadTask = server.getScheduler().runTaskTimer(host, this::tickPreloads, 1, 1);
        preloads.put(job.world, job);
        return job.result;
    }

    private void tickPreloads() {
        for (PendingChunk pending : List.copyOf(pendingChunks)) {
            if (pending.future.isDone() && pendingChunks.remove(pending)) finishChunk(pending);
        }
        int available = MAX_PENDING_CHUNKS - pendingChunks.size();
        for (int i = 0; i < available && !closed; i++) {
            Preload job = preloads.values().stream().filter(preload -> !preload.exhausted).findFirst().orElse(null);
            if (job == null) break;
            try {
                checkBlockWorld(job.world);
                var future = job.world.requireWorld().getChunkAtAsync(job.x, job.z, true);
                pendingChunks.add(new PendingChunk(job, future));
                job.pending++;
                job.exhausted = !job.advance();
                if (preloads.remove(job.world, job)) preloads.put(job.world, job);
            } catch (RuntimeException failure) {
                finishPreload(job, failure);
            }
        }
        stopIdlePreloadTask();
    }

    private void finishChunk(PendingChunk pending) {
        Preload job = pending.job;
        job.pending--;
        if (preloads.get(job.world) != job) {
            if (job.world.cleanupAfterPreload) cleanupDisabledWorld(job.world);
            return;
        }
        try {
            checkBlockWorld(job.world);
            if (pending.future.getNow(null) == null) throw new IllegalStateException("Chunk load failed");
            if (job.exhausted && job.pending == 0) finishPreload(job, null);
        } catch (RuntimeException failure) {
            finishPreload(job, failure);
        }
    }

    private void finishPreload(Preload job, Throwable failure) {
        if (!preloads.remove(job.world, job)) return;
        if (failure == null) job.result.complete(null);
        else job.result.completeExceptionally(failure);
    }

    private void stopIdlePreloadTask() {
        if (preloads.isEmpty() && (pendingChunks.isEmpty() || closed) && preloadTask != null) {
            preloadTask.cancel();
            preloadTask = null;
        }
    }

    private void cancelPreload(ManagedWorld world, String reason) {
        Preload job = preloads.remove(world);
        if (job != null) job.result.completeExceptionally(new IllegalStateException(reason));
        stopIdlePreloadTask();
    }

    @Override
    public CompletableFuture<WorldInstance> create(Plugin owner, WorldSettings settings) {
        CompletableFuture<WorldInstance> result = new CompletableFuture<>();
        creations.add(result);
        result.whenComplete((instance, failure) -> creations.remove(result));
        if (closed) {
            result.completeExceptionally(new IllegalStateException("WorldService is closed"));
        } else {
            dispatch(result, () -> startCreation(owner, settings, result));
        }
        return result.thenApply(instance -> instance);
    }

    private void startCreation(Plugin owner, WorldSettings settings, CompletableFuture<WorldInstance> result) {
        checkReady();
        Objects.requireNonNull(settings);
        checkOwnerActive(owner);
        String name = settings.getName();
        if (names.containsKey(key(name)) || server.getWorld(name) != null) {
            throw new IllegalStateException("World name already in use: " + name);
        }
        ManagedWorld instance = new ManagedWorld(owner, settings);
        instance.creation = result;
        names.put(key(name), instance);
        worlds.put(instance.id, instance);
        try {
            disk.execute(() -> reserveForCreation(instance, result));
        } catch (RuntimeException failure) {
            forgetReservation(instance);
            throw failure;
        }
    }

    private void reserveForCreation(ManagedWorld instance, CompletableFuture<WorldInstance> result) {
        if (result.isDone()) {
            if (!closed) dispatch(result, () -> forgetReservation(instance));
            return;
        }
        try {
            storage.reserve(instance.getName(), instance.id, instance.settings.isTemporary());
        } catch (IOException | RuntimeException failure) {
            dispatch(result, () -> {
                forgetReservation(instance);
                result.completeExceptionally(failure);
            });
            return;
        }
        dispatch(result, () -> prepareCreatedWorld(instance, result));
    }

    private void prepareCreatedWorld(ManagedWorld instance, CompletableFuture<WorldInstance> result) {
        if (closed || worlds.get(instance.id) != instance) return;
        if (result.isDone() || !instance.owner.isEnabled()) {
            forgetReservation(instance);
            disk.execute(() -> removeUnusedReservation(instance));
            result.completeExceptionally(new IllegalStateException("Owner is disabled"));
            return;
        }
        try {
            CuboidRegion region = creationRegion(instance.settings);
            Preload preload = region == null ? null : new Preload(instance, region);
            instance.opening = true;
            try {
                openWorld(instance);
            } finally {
                instance.opening = false;
            }
            if (result.isDone() || closed || !instance.owner.isEnabled()) {
                throw new IllegalStateException("World creation interrupted");
            }
            if (preload == null) finishCreation(instance, result, null);
            else enqueuePreload(preload).whenComplete((ignored, failure) -> finishCreation(instance, result, failure));
        } catch (RuntimeException failure) {
            finishCreation(instance, result, failure);
        }
    }

    private static CuboidRegion creationRegion(WorldSettings settings) {
        if (settings.getPreloadRegion() != null) return settings.getPreloadRegion();
        if (settings.getSchematic() == null) return null;
        BlockPosition min = settings.getOffset();
        BlockPosition max = settings.getSchematic().getBounds().getMax();
        return new CuboidRegion(min, min.add(max.getX(), max.getY(), max.getZ()));
    }

    private void finishCreation(ManagedWorld instance, CompletableFuture<WorldInstance> result, Throwable failure) {
        if (instance.creation != result) return;
        try {
            if (failure == null) {
                checkBlockWorld(instance);
                instance.settings.getInitializer().accept(instance.world);
                if (closed || !instance.owner.isEnabled() || result.isDone()) {
                    throw new IllegalStateException("World creation interrupted");
                }
                instance.state = WorldState.READY;
            }
        } catch (RuntimeException initializationFailure) {
            failure = initializationFailure;
        }
        instance.creation = null;
        if (failure == null) result.complete(instance);
        else {
            instance.state = WorldState.FAILED;
            boolean interrupted = result.isDone() || !instance.owner.isEnabled();
            result.completeExceptionally(failure);
            if (interrupted && !closed && instance.settings.isTemporary()) {
                cleanupDisabledWorld(instance);
            }
        }
    }

    private void forgetReservation(ManagedWorld instance) {
        instance.creation = null;
        instance.state = WorldState.FAILED;
        names.remove(key(instance.getName()), instance);
        worlds.remove(instance.id, instance);
    }

    private void removeUnusedReservation(ManagedWorld instance) {
        try {
            storage.verifyOwned(instance.getName(), instance.id);
            storage.deleteOwned(instance.getName(), instance.id);
        } catch (IOException | RuntimeException failure) {
            if (java.nio.file.Files.exists(storage.resolve(instance.getName()))) {
                host.getLogger().warning("Could not remove unused world directory " + instance.getName());
            }
        }
    }

    private void dispatch(CompletableFuture<?> result, Runnable task) {
        try {
            mainThread.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException failure) {
                    result.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
        }
    }

    @Override
    public CompletableFuture<WorldInstance> load(WorldInstance instance) {
        return operation(() -> {
            ManagedWorld managed = requireManaged(instance);
            requireState(managed, WorldState.UNLOADED);
            if (!managed.owner.isEnabled()) throw new IllegalStateException("Owner is disabled");
            managed.state = WorldState.LOADING;
            return open(managed);
        });
    }

    private ManagedWorld open(ManagedWorld instance) {
        try {
            storage.verifyOwned(instance.getName(), instance.id);
            openWorld(instance);
            instance.settings.getInitializer().accept(instance.world);
            instance.state = WorldState.READY;
            return instance;
        } catch (IOException failure) {
            instance.state = WorldState.FAILED;
            throw new UncheckedIOException(failure);
        } catch (RuntimeException failure) {
            instance.state = WorldState.FAILED;
            throw failure;
        }
    }

    private void openWorld(ManagedWorld instance) {
        if (server.getWorld(instance.getName()) != null) throw new IllegalStateException("World already loaded");
        WorldSettings settings = instance.settings;
        var generator = settings.getGenerator();
        if (settings.getSchematic() != null) {
            generator = new SchematicGenerator(server, settings.getSchematic(), settings.getOffset());
        }
        WorldCreator creator = new WorldCreator(settings.getName())
                .environment(settings.getEnvironment()).seed(settings.getSeed())
                .generator(generator == null ? new VoidGenerator() : generator)
                .generateStructures(settings.getGenerator() != null);
        instance.world = Objects.requireNonNull(server.createWorld(creator), "Bukkit did not create world");
        instance.world.setAutoSave(settings.isAutoSave());
        instance.world.setKeepSpawnInMemory(settings.isKeepSpawnInMemory());
        settings.getGameRules().forEach((rule, value) -> applyRule(instance.world, rule, value));
    }

    private static <T> void applyRule(World world, GameRule<T> rule, Object value) {
        if (!world.setGameRule(rule, rule.getType().cast(value))) {
            throw new IllegalArgumentException("Unsupported game rule: " + rule.getName());
        }
    }

    @Override
    public CompletableFuture<Void> unload(WorldInstance instance, boolean save) {
        return operation(() -> {
            ManagedWorld managed = requireManaged(instance);
            requireState(managed, WorldState.READY, WorldState.FAILED);
            unloadNow(managed, save);
            return null;
        });
    }

    private void unloadNow(ManagedWorld instance, boolean save) {
        World world = instance.world;
        if (world != null) {
            if (server.getWorld(world.getUID()) != world || !world.getPlayers().isEmpty()) {
                throw new IllegalStateException("Cannot unload world: " + instance.getName());
            }
            WorldState previous = instance.state;
            instance.state = WorldState.UNLOADING;
            try {
                if (!server.unloadWorld(world, save)) throw new IllegalStateException("Bukkit refused world unload");
            } catch (RuntimeException failure) {
                instance.state = previous;
                throw failure;
            }
            instance.world = null;
        }
        instance.state = WorldState.UNLOADED;
        cancelBlockBatch(instance, new IllegalStateException("World unloaded"));
        cancelPreload(instance, "World unloaded");
    }

    @Override
    public CompletableFuture<Void> delete(WorldInstance instance) {
        try {
            checkReady();
            ManagedWorld managed = requireManaged(instance);
            requireState(managed, WorldState.READY, WorldState.UNLOADED, WorldState.FAILED);
            if (!managed.settings.isTemporary()) throw new IllegalStateException("World is permanent");
            storage.verifyOwned(managed.getName(), managed.id);
            World loaded = server.getWorld(managed.getName());
            if (loaded != null && loaded != managed.world) throw new IllegalStateException("Another world is loaded");
            unloadNow(managed, false);
            if (server.getWorld(managed.getName()) != null) throw new IllegalStateException("World still loaded");
            storage.detachTemporary(managed.getName(), managed.id);
            managed.state = WorldState.DELETING;
            CompletableFuture<Void> result = new CompletableFuture<>();
            deletions.put(managed, result);
            try {
                disk.execute(() -> deleteDirectory(managed, result));
            } catch (RuntimeException failure) {
                deletions.remove(managed);
                managed.state = WorldState.FAILED;
                throw failure;
            }
            return result.thenApply(ignored -> null);
        } catch (RuntimeException | IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    @Override
    public CompletableFuture<Void> deleteAll(Plugin owner) {
        try {
            checkReady();
            Objects.requireNonNull(owner);
            CompletableFuture<Void> existing = ownerCleanups.get(owner);
            if (existing != null) return existing.thenApply(ignored -> null);
            CompletableFuture<Void> result = new CompletableFuture<>();
            ownerCleanups.put(owner, result);
            result.whenComplete((ignored, failure) -> ownerCleanups.remove(owner, result));
            try {
                CompletableFuture<Void> pools = poolService == null
                        ? CompletableFuture.completedFuture(null) : poolService.deleteAll(owner);
                pools.whenComplete((ignored, poolFailure) -> dispatch(result, () -> {
                    if (result.isDone()) return;
                    deleteTemporaryWorlds(owner).whenComplete((deleted, worldFailure) -> {
                        ownerCleanups.remove(owner, result);
                        if (poolFailure != null) {
                            if (worldFailure != null && worldFailure != poolFailure) poolFailure.addSuppressed(worldFailure);
                            result.completeExceptionally(poolFailure);
                        } else if (worldFailure != null) result.completeExceptionally(worldFailure);
                        else result.complete(null);
                    });
                }));
            } catch (RuntimeException failure) {
                result.completeExceptionally(failure);
            }
            return result.thenApply(ignored -> null);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private CompletableFuture<Void> deleteTemporaryWorlds(Plugin owner) {
        return CompletableFuture.allOf(List.copyOf(worlds.values()).stream()
                .filter(world -> world.owner == owner && world.settings.isTemporary())
                .map(this::deleteWhenIdle)
                .toArray(CompletableFuture<?>[]::new));
    }

    private CompletableFuture<Void> deleteWhenIdle(ManagedWorld world) {
        CompletableFuture<Void> deletion = deletions.get(world);
        if (deletion != null) return deletion;
        CompletableFuture<?> busy = world.creation != null ? world.creation : resets.get(world);
        if (busy == null || busy.isDone()) return delete(world);
        CompletableFuture<Void> result = new CompletableFuture<>();
        busy.whenComplete((ignored, failure) -> dispatch(result, () -> {
            checkReady();
            if (worlds.get(world.id) != world) result.complete(null);
            else deleteWhenIdle(world).whenComplete((deleted, deleteFailure) -> {
                if (deleteFailure != null) result.completeExceptionally(deleteFailure);
                else result.complete(null);
            });
        }));
        return result;
    }

    private void deleteDirectory(ManagedWorld instance, CompletableFuture<Void> result) {
        Exception error = null;
        try {
            storage.deleteDetached(instance.id);
        } catch (IOException | RuntimeException failure) {
            error = failure;
        }
        Exception outcome = error;
        try {
            mainThread.execute(() -> {
                if (deletions.remove(instance) == null) return;
                if (outcome == null) {
                    instance.state = WorldState.DELETED;
                    names.remove(key(instance.getName()));
                    worlds.remove(instance.id);
                    result.complete(null);
                } else {
                    instance.state = WorldState.FAILED;
                    result.completeExceptionally(outcome);
                }
            });
        } catch (RuntimeException schedulerFailure) {
            if (outcome != null) schedulerFailure.addSuppressed(outcome);
            result.completeExceptionally(schedulerFailure);
        }
    }

    @Override
    public CompletableFuture<WorldInstance> recreate(WorldInstance instance) {
        return operation(() -> requireManaged(instance)).thenCompose(managed ->
                delete(managed).thenCompose(ignored -> create(managed.owner, managed.settings)));
    }

    @Override
    public Optional<WorldInstance> get(UUID id) {
        checkThread();
        return Optional.ofNullable(worlds.get(id));
    }

    @Override
    public Optional<WorldInstance> get(String name) {
        checkThread();
        return Optional.ofNullable(names.get(key(name)));
    }

    @Override
    public Optional<WorldInstance> get(World world) {
        checkThread();
        ManagedWorld managed = names.get(key(Objects.requireNonNull(world).getName()));
        return managed != null && managed.world == world ? Optional.of(managed) : Optional.empty();
    }

    @Override
    public Collection<WorldInstance> getWorlds(Plugin owner) {
        checkThread();
        return worlds.values().stream().filter(world -> world.owner == owner)
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public void close() {
        checkThread();
        if (closed) return;
        closed = true;
        HandlerList.unregisterAll(this);
        for (var cleanup : List.copyOf(ownerCleanups.values())) {
            cleanup.completeExceptionally(new IllegalStateException("WorldService closed"));
        }
        creations.forEach(result -> result.completeExceptionally(new IllegalStateException("WorldService closed")));
        for (ManagedWorld instance : List.copyOf(worlds.values())) {
            cancelWorldWork(instance, "WorldService closed");
        }
        for (ManagedWorld instance : List.copyOf(preloads.keySet())) {
            cancelPreload(instance, "WorldService closed");
        }
        pendingChunks.clear();
        stopIdlePreloadTask();
        deletions.forEach((instance, future) -> {
            instance.state = WorldState.FAILED;
            future.completeExceptionally(new IllegalStateException("WorldService closed during deletion"));
        });
        deletions.clear();
        for (ManagedWorld instance : List.copyOf(worlds.values())) {
            if (instance.state == WorldState.DELETING || instance.opening) continue;
            if (instance.creation != null && instance.world == null) {
                try {
                    disk.execute(() -> removeUnusedReservation(instance));
                } catch (RuntimeException failure) {
                    host.getLogger().warning("Could not queue cleanup for " + instance.getName());
                }
                continue;
            }
            try {
                unloadNow(instance, !instance.settings.isTemporary());
                if (instance.settings.isTemporary() && server.getWorld(instance.getName()) == null) {
                    storage.detachTemporary(instance.getName(), instance.id);
                    disk.execute(() -> {
                        try {
                            storage.deleteDetached(instance.id);
                        } catch (IOException | RuntimeException failure) {
                            host.getLogger().warning("Could not remove " + instance.getName() + ": " + failure.getMessage());
                        }
                    });
                }
            } catch (IOException | RuntimeException failure) {
                host.getLogger().warning("Could not unload " + instance.getName() + ": " + failure.getMessage());
            }
        }
        disk.shutdown();
    }

    private <T> CompletableFuture<T> operation(Supplier<T> action) {
        try {
            checkReady();
            return CompletableFuture.completedFuture(action.get());
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private ManagedWorld requireManaged(WorldInstance instance) {
        ManagedWorld managed = worlds.get(Objects.requireNonNull(instance).getId());
        if (managed != instance) throw new IllegalArgumentException("Foreign world instance");
        return managed;
    }

    private static void requireState(ManagedWorld instance, WorldState... allowed) {
        for (WorldState state : allowed) {
            if (instance.state == state) return;
        }
        throw new IllegalStateException("Invalid world state: " + instance.state);
    }

    private void checkReady() {
        checkThread();
        if (closed) throw new IllegalStateException("WorldService is closed");
    }

    private void checkThread() {
        if (!server.isPrimaryThread()) throw new IllegalStateException("WorldService requires the Bukkit main thread");
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static final class PendingChunk {
        private final Preload job;
        private final CompletableFuture<Chunk> future;

        private PendingChunk(Preload job, CompletableFuture<Chunk> future) {
            this.job = job;
            this.future = Objects.requireNonNull(future);
        }
    }

    private static final class Preload {
        private final ManagedWorld world;
        private final int minZ;
        private final int maxX;
        private final int maxZ;
        private final CompletableFuture<Void> result = new CompletableFuture<>();
        private int x;
        private int z;
        private int pending;
        private boolean exhausted;

        private Preload(ManagedWorld world, CuboidRegion region) {
            this.world = world;
            x = Math.floorDiv(region.getMin().getX(), 16);
            z = minZ = Math.floorDiv(region.getMin().getZ(), 16);
            maxX = Math.floorDiv(region.getMax().getX(), 16);
            maxZ = Math.floorDiv(region.getMax().getZ(), 16);
            if ((long) (maxX - x + 1) * (maxZ - z + 1) > MAX_PRELOAD_CHUNKS) {
                throw new IllegalArgumentException("Too many chunks to preload");
            }
        }

        private boolean advance() {
            if (z < maxZ) {
                z++;
                return true;
            }
            if (x == maxX) return false;
            x++;
            z = minZ;
            return true;
        }
    }

    @Getter
    private static final class ManagedWorld implements WorldInstance {
        private final UUID id = UUID.randomUUID();
        private final long createdAt = System.currentTimeMillis();
        private final Plugin owner;
        private final WorldSettings settings;
        private volatile WorldState state = WorldState.CREATING;
        private volatile World world;
        private CompletableFuture<WorldInstance> creation;
        private boolean opening;
        private boolean cleanupAfterPreload;

        private ManagedWorld(Plugin owner, WorldSettings settings) {
            this.owner = owner;
            this.settings = settings;
        }

        @Override
        public String getName() {
            return settings.getName();
        }

        @Override
        public World requireWorld() {
            World loaded = world;
            if (loaded == null) throw new IllegalStateException("World is not loaded: " + getName());
            return loaded;
        }

        @Override
        public boolean isLoaded() {
            return world != null;
        }
    }
}
