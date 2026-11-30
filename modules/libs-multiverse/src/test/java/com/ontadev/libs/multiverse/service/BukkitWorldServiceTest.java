package com.ontadev.libs.multiverse.service;

import com.ontadev.libs.multiverse.model.WorldInstance;
import com.ontadev.libs.multiverse.model.WorldSettings;
import com.ontadev.libs.multiverse.model.WorldState;
import com.ontadev.libs.multiverse.model.BlockPosition;
import com.ontadev.libs.multiverse.model.CuboidRegion;
import com.ontadev.libs.multiverse.reset.ResetPlan;
import com.ontadev.libs.multiverse.pool.WorldPoolService;
import org.bukkit.Chunk;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.mockito.ArgumentCaptor;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.entity.Player;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BukkitWorldServiceTest {
    @TempDir Path root;

    private final Server server = mock(Server.class);
    private final Plugin host = mock(Plugin.class);
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final BukkitTask timer = mock(BukkitTask.class);
    private final LinkedBlockingQueue<Runnable> mainTasks = new LinkedBlockingQueue<>();

    @BeforeEach
    void configureServer() {
        Thread mainThread = Thread.currentThread();
        when(host.getServer()).thenReturn(server);
        when(host.isEnabled()).thenReturn(true);
        when(server.isPrimaryThread()).thenAnswer(call -> Thread.currentThread() == mainThread);
        when(server.getWorldContainer()).thenReturn(root.toFile());
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTaskTimer(eq(host), any(Runnable.class), eq(1L), eq(1L))).thenReturn(timer);
        when(scheduler.runTask(eq(host), any(Runnable.class))).thenAnswer(call -> {
            mainTasks.add(call.getArgument(1));
            return mock(BukkitTask.class);
        });
    }

    private World mockLoadedWorld() {
        World world = mock(World.class);
        UUID id = UUID.randomUUID();
        when(world.getUID()).thenReturn(id);
        when(server.getWorld(id)).thenReturn(world);
        return world;
    }

    private void runMainTask() throws InterruptedException {
        Runnable task = mainTasks.poll(5, TimeUnit.SECONDS);
        assertNotNull(task, "Expected a scheduled main-thread task");
        task.run();
    }

    private Runnable captureTick() {
        ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runTaskTimer(eq(host), tick.capture(), eq(1L), eq(1L));
        return tick.getValue();
    }

    @Test
    void deleteAllWaitsForPoolsAndPreservesPermanentWorlds() throws InterruptedException {
        World temporary = mockLoadedWorld();
        World permanent = mockLoadedWorld();
        when(server.createWorld(any(WorldCreator.class))).thenReturn(temporary).thenReturn(permanent);
        when(server.unloadWorld(temporary, false)).thenReturn(true);
        when(server.unloadWorld(permanent, true)).thenReturn(true);
        var pools = mock(WorldPoolService.class);
        var poolShutdown = new CompletableFuture<Void>();
        when(pools.deleteAll(host)).thenReturn(poolShutdown);

        try (BukkitWorldService service = new BukkitWorldService(host)) {
            service.registerPoolService(pools);
            var pending = service.create(host, WorldSettings.builder().name("temporary").build());
            runMainTask();
            pending.join();
            var permanentCreation = service.create(host,
                    WorldSettings.builder().name("permanent").temporary(false).build());
            runMainTask();
            var permanentInstance = permanentCreation.join();

            var deletion = service.deleteAll(host);
            var concurrentDeletion = service.deleteAll(host);
            verify(pools).deleteAll(host);
            verify(server, never()).unloadWorld(temporary, false);
            assertFalse(deletion.isDone());
            assertThrows(CompletionException.class, () ->
                    service.create(host, WorldSettings.builder().name("during_cleanup").build()).join());

            poolShutdown.complete(null);
            runMainTask();
            deletion.join();
            concurrentDeletion.join();
            assertSame(permanentInstance, service.get("permanent").orElseThrow());
            assertTrue(service.get("temporary").isEmpty());
            assertFalse(Files.exists(root.resolve("temporary")));
            verify(server, never()).unloadWorld(eq(permanent), anyBoolean());
        }
    }

    @Test
    void preloadsNegativeRegionAcrossTicksAndStopsTimer() throws InterruptedException {
        World world = mockLoadedWorld();
        when(server.createWorld(any(WorldCreator.class))).thenReturn(world);
        when(server.unloadWorld(world, true)).thenReturn(true);
        var requests = new ArrayList<CompletableFuture<Chunk>>();
        when(world.getChunkAtAsync(anyInt(), anyInt(), eq(true))).thenAnswer(call -> {
            var chunk = new CompletableFuture<Chunk>();
            requests.add(chunk);
            return chunk;
        });

        try (BukkitWorldService service = new BukkitWorldService(host)) {
            var creation = service.create(host, WorldSettings.builder().name("arena").temporary(false).build());
            runMainTask();
            WorldInstance instance = creation.join();
            var future = service.preload(instance,
                    new CuboidRegion(new BlockPosition(-17, 0, -1), new BlockPosition(16, 0, 0)));
            Runnable tick = captureTick();
            tick.run();
            tick.run();
            assertEquals(2, requests.size());
            assertFalse(future.isDone());
            Chunk loaded = mock(Chunk.class);
            for (int i = 0; i < 8; i += 2) {
                requests.get(i).complete(loaded);
                requests.get(i + 1).complete(loaded);
                tick.run();
            }
            assertTrue(future.isDone());
            assertDoesNotThrow(future::join);
            verify(world, times(8)).getChunkAtAsync(anyInt(), anyInt(), eq(true));
            verify(world).getChunkAtAsync(-2, -1, true);
            verify(world).getChunkAtAsync(1, 0, true);
            verify(timer).cancel();
        }
    }

    @Test
    void disablingOwnerWaitsForOutstandingChunksBeforeUnloading() throws InterruptedException {
        Plugin owner = mock(Plugin.class);
        World world = mockLoadedWorld();
        when(owner.isEnabled()).thenReturn(true);
        when(server.createWorld(any(WorldCreator.class))).thenReturn(world);
        when(server.unloadWorld(world, false)).thenReturn(true);
        var first = new CompletableFuture<Chunk>();
        var second = new CompletableFuture<Chunk>();
        when(world.getChunkAtAsync(0, 0, true)).thenReturn(first);
        when(world.getChunkAtAsync(1, 0, true)).thenReturn(second);
        var initialized = new AtomicBoolean();

        try (BukkitWorldService service = new BukkitWorldService(host)) {
            var region = new CuboidRegion(new BlockPosition(0, 64, 0), new BlockPosition(32, 64, 0));
            var creation = service.create(owner, WorldSettings.builder().name("arena").preloadRegion(region)
                    .initializer(loaded -> initialized.set(true)).build());
            runMainTask();
            var instance = service.get("arena").orElseThrow();
            Runnable tick = captureTick();
            tick.run();
            verify(world).getChunkAtAsync(0, 0, true);
            verify(world).getChunkAtAsync(1, 0, true);

            when(owner.isEnabled()).thenReturn(false);
            PluginDisableEvent event = mock(PluginDisableEvent.class);
            when(event.getPlugin()).thenReturn(owner);
            service.onOwnerDisable(event);
            assertTrue(creation.isCompletedExceptionally());
            assertEquals(WorldState.FAILED, instance.getState());
            assertFalse(initialized.get());
            assertTrue(Files.isDirectory(root.resolve("arena")));
            verify(server, never()).unloadWorld(world, false);

            first.complete(mock(Chunk.class));
            tick.run();
            verify(server, never()).unloadWorld(world, false);

            second.completeExceptionally(new IllegalStateException("Chunk request failed"));
            tick.run();
            verify(server).unloadWorld(world, false);
            verify(world, never()).getChunkAtAsync(2, 0, true);
            runMainTask();
            assertEquals(WorldState.DELETED, instance.getState());
            assertTrue(service.get("arena").isEmpty());
            assertFalse(Files.exists(root.resolve("arena")));
            assertFalse(initialized.get());
        }
    }

    @Test
    void createFromWorkerWaitsForPreloadAndInitializer() throws Exception {
        World world = mockLoadedWorld();
        when(server.createWorld(any(WorldCreator.class))).thenReturn(world);
        when(server.unloadWorld(world, true)).thenReturn(true);
        when(world.getChunkAtAsync(anyInt(), anyInt(), eq(true))).thenReturn(CompletableFuture.completedFuture(mock(Chunk.class)));
        var initialized = new AtomicBoolean();

        try (BukkitWorldService service = new BukkitWorldService(host)) {
            var region = new CuboidRegion(new BlockPosition(0, 64, 0), new BlockPosition(64, 64, 0));
            var settings = WorldSettings.builder().name("arena").temporary(false).preloadRegion(region)
                    .initializer(loaded -> {
                        assertTrue(server.isPrimaryThread());
                        verify(world, times(5)).getChunkAtAsync(anyInt(), anyInt(), eq(true));
                        initialized.set(true);
                    }).build();
            var result = CompletableFuture.supplyAsync(() -> service.create(host, settings)).get(5, TimeUnit.SECONDS);
            assertFalse(result.isDone());
            verify(server, never()).createWorld(any(WorldCreator.class));
            runMainTask();
            runMainTask();

            Runnable tick = captureTick();
            tick.run();
            assertFalse(result.isDone());
            assertFalse(initialized.get());
            for (int i = 0; i < 3; i++) tick.run();
            assertTrue(initialized.get());
            assertEquals(WorldState.READY, result.get(5, TimeUnit.SECONDS).getState());
        }
    }

    @Test
    void snapshotsAirAndRestoresOnlyChangedBlocksBeforeNextAction() throws InterruptedException {
        World world = mockLoadedWorld();
        Block first = mock(Block.class);
        Block second = mock(Block.class);
        BlockData air = mock(BlockData.class);
        BlockData snow = mock(BlockData.class);
        when(server.createWorld(any(WorldCreator.class))).thenReturn(world);
        when(server.unloadWorld(world, true)).thenReturn(true);
        when(world.getMaxHeight()).thenReturn(256);
        when(world.getBlockAt(-2, 64, 0)).thenReturn(first);
        when(world.getBlockAt(-1, 64, 0)).thenReturn(second);
        when(first.getBlockData()).thenReturn(air);
        when(second.getBlockData()).thenReturn(snow);
        when(first.getX()).thenReturn(-2);
        when(second.getX()).thenReturn(-1);
        when(first.getY()).thenReturn(64);
        when(second.getY()).thenReturn(64);
        when(air.getAsString()).thenReturn("minecraft:air");
        when(snow.getAsString()).thenReturn("minecraft:snow");
        when(server.createBlockData("minecraft:air")).thenReturn(air);
        when(server.createBlockData("minecraft:snow")).thenReturn(snow);

        try (BukkitWorldService service = new BukkitWorldService(host)) {
            var creation = service.create(host, WorldSettings.builder().name("arena").temporary(false).build());
            runMainTask();
            WorldInstance instance = creation.join();
            var region = new CuboidRegion(new BlockPosition(-2, 64, 0), new BlockPosition(-1, 64, 0));
            var capture = service.snapshot(instance, region);
            ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskTimer(eq(host), tick.capture(), eq(1L), eq(1L));
            for (int i = 0; i < 2 && !capture.isDone(); i++) tick.getValue().run();
            assertTrue(capture.isDone());
            var snapshot = capture.join();
            assertEquals("minecraft:air", snapshot.getBlockState(-2, 64, 0));
            when(first.getBlockData()).thenReturn(snow);

            when(world.getPlayers()).thenReturn(List.of(mock(Player.class)));
            assertThrows(CompletionException.class, () -> service.restore(instance, snapshot).join());
            assertEquals(WorldState.READY, instance.getState());
            when(world.getPlayers()).thenReturn(List.of());

            CompletableFuture<Void> barrier = new CompletableFuture<>();
            var reset = service.reset(instance, ResetPlan.builder().region(snapshot)
                    .customAsync(context -> barrier).build());
            assertEquals(WorldState.RESETTING, instance.getState());
            assertThrows(CompletionException.class, () -> service.unload(instance, true).join());
            verify(scheduler, times(2)).runTaskTimer(eq(host), tick.capture(), eq(1L), eq(1L));
            for (int i = 0; i < 2; i++) tick.getValue().run();
            verify(first).setBlockData(air, false);
            verify(second, never()).setBlockData(any(), anyBoolean());
            assertFalse(reset.isDone());
            CompletableFuture.runAsync(() ->
                    barrier.completeExceptionally(new IllegalStateException("Reset action failed"))).join();
            assertEquals(WorldState.RESETTING, instance.getState());
            runMainTask();
            assertThrows(CompletionException.class, reset::join);
            assertEquals(WorldState.FAILED, instance.getState());
        }
    }

    @Test
    void refusesDeletionWithPlayersAndCanReloadUnloadedInstance() throws InterruptedException {
        Plugin owner = mock(Plugin.class);
        World world = mockLoadedWorld();
        when(owner.isEnabled()).thenReturn(true);
        when(server.createWorld(any(WorldCreator.class))).thenReturn(world);
        try (BukkitWorldService service = new BukkitWorldService(host)) {
            var creation = service.create(owner, WorldSettings.builder().name("arena").build());
            runMainTask();
            WorldInstance instance = creation.join();
            assertEquals(WorldState.READY, instance.getState());
            assertSame(world, instance.requireWorld());
            when(world.getPlayers()).thenReturn(List.of(mock(Player.class)));
            assertThrows(CompletionException.class, () -> service.delete(instance).join());
            verify(server, never()).unloadWorld(any(World.class), anyBoolean());
            assertTrue(Files.isDirectory(root.resolve("arena")));

            when(world.getPlayers()).thenReturn(List.of());
            when(server.unloadWorld(world, false)).thenReturn(true);
            service.unload(instance, false).join();
            assertEquals(WorldState.UNLOADED, instance.getState());
            assertThrows(IllegalStateException.class, instance::requireWorld);
            assertSame(instance, service.load(instance).join());
            assertEquals(WorldState.READY, instance.getState());
        }
    }
}
