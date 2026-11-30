package com.ontadev.libs.multiverse.pool;

import com.ontadev.libs.multiverse.model.WorldInstance;
import com.ontadev.libs.multiverse.model.WorldSettings;
import com.ontadev.libs.multiverse.reset.ResetPlan;
import com.ontadev.libs.multiverse.service.BukkitWorldService;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BukkitWorldPoolTest {
    private final BukkitWorldService worlds = mock(BukkitWorldService.class);
    private final Plugin owner = mock(Plugin.class);
    private final ResetPlan plan = ResetPlan.builder().build();

    @Test
    void servesQueueInOrderAndDoesNotReuseAWorldUntilResetCompletes() {
        var pool = pool(1, 1);
        var creation = new CompletableFuture<WorldInstance>();
        var reset = new CompletableFuture<Void>();
        WorldInstance instance = world();
        when(worlds.create(eq(owner), any())).thenReturn(creation);
        when(worlds.resetLeased(instance, plan)).thenReturn(reset);
        pool.tick();

        var first = pool.acquire();
        var cancelled = pool.acquire();
        var next = pool.acquire();
        cancelled.cancel(false);
        pool.tick();
        verify(worlds, times(1)).create(eq(owner), any());
        assertEquals(1, pool.getStats().getCreating());

        creation.complete(instance);
        var oldLease = first.join();
        assertFalse(next.isDone());
        var release = oldLease.release();
        assertFalse(next.isDone());
        assertEquals(1, pool.getStats().getResetting());

        reset.complete(null);
        assertDoesNotThrow(release::join);
        var newLease = next.join();
        assertSame(instance, newLease.getInstance());
        assertNotEquals(oldLease.getId(), newLease.getId());
        assertDoesNotThrow(() -> oldLease.release().join());
        assertThrows(CompletionException.class, () -> oldLease.discard().join());
        verify(worlds, times(1)).resetLeased(instance, plan);
        verify(worlds, times(2)).markLeased(instance);

    }

    @Test
    void shutdownWaitsForActiveLeaseBeforeDeletingWorld() {
        var pool = pool(0, 1);
        WorldInstance instance = world();
        when(worlds.create(eq(owner), any())).thenReturn(CompletableFuture.completedFuture(instance));
        when(worlds.delete(instance)).thenReturn(CompletableFuture.completedFuture(null));
        var request = pool.acquire();
        pool.tick();
        var activeLease = request.join();

        var shutdown = pool.shutdown();
        assertFalse(shutdown.isDone());
        activeLease.release().join();
        assertDoesNotThrow(shutdown::join);
        verify(worlds).delete(instance);
        assertEquals(0, pool.getStats().getTotal());
    }

    @Test
    void honorsConcurrentCreationAndTotalWorldLimits() {
        var pool = pool(0, 2);
        var first = new CompletableFuture<WorldInstance>();
        var second = new CompletableFuture<WorldInstance>();
        when(worlds.create(eq(owner), any())).thenReturn(first).thenReturn(second);
        var one = pool.acquire();
        var two = pool.acquire();
        var three = pool.acquire();
        pool.tick();
        pool.tick();
        verify(worlds, times(1)).create(eq(owner), any());

        first.complete(world());
        assertTrue(one.isDone());
        pool.tick();
        second.complete(world());
        assertTrue(two.isDone());
        assertFalse(three.isDone());
        pool.tick();
        verify(worlds, times(2)).create(eq(owner), any());
        assertEquals(2, pool.getStats().getInUse());
        assertEquals(1, pool.getStats().getWaiting());
    }

    @Test
    void expiresQueuedRequest() {
        var pool = pool(0, 1);
        var request = pool.acquire(Duration.ofNanos(1));

        pool.tick();

        var failure = assertThrows(CompletionException.class, request::join);
        assertInstanceOf(TimeoutException.class, failure.getCause());
        assertEquals(0, pool.getStats().getWaiting());
    }

    @Test
    void deletesAfterResetFailureAndDoesNotLeaseDirtyWorld() {
        var pool = pool(0, 1);
        WorldInstance instance = world();
        when(worlds.create(eq(owner), any())).thenReturn(CompletableFuture.completedFuture(instance));
        when(worlds.resetLeased(instance, plan)).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("reset")));
        var deletion = new CompletableFuture<Void>();
        when(worlds.delete(instance)).thenReturn(deletion);
        var acquired = pool.acquire();
        pool.tick();
        var waiting = pool.acquire();
        var released = acquired.join().release();
        assertEquals(1, pool.getStats().getDeleting());
        assertFalse(waiting.isDone());
        pool.tick();
        verify(worlds, times(1)).create(eq(owner), any());
        deletion.complete(null);
        assertThrows(CompletionException.class, released::join);
        assertEquals(0, pool.getStats().getTotal());
    }

    private BukkitWorldPool pool(int minimum, int maximum) {
        return new BukkitWorldPool(mock(BukkitWorldPoolService.class), worlds, owner,
                WorldPoolSettings.builder().id("spleef").minReady(minimum).maxWorlds(maximum)
                        .worldFactory(index -> WorldSettings.builder().name("arena_" + index).build())
                        .resetPlan(plan).build());
    }

    private WorldInstance world() {
        WorldInstance instance = mock(WorldInstance.class);
        when(instance.requireWorld()).thenReturn(mock(World.class));
        return instance;
    }
}
