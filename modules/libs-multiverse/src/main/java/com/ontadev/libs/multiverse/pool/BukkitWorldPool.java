package com.ontadev.libs.multiverse.pool;

import com.ontadev.libs.multiverse.model.WorldInstance;
import com.ontadev.libs.multiverse.model.WorldSettings;
import com.ontadev.libs.multiverse.service.BukkitWorldService;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class BukkitWorldPool implements WorldPool {
    private static final int MAX_WAITERS = 1024;
    private static final long RETRY_DELAY = TimeUnit.SECONDS.toNanos(1);

    private enum State { CREATING, READY, IN_USE, RESETTING, DELETING, FAILED }

    private final BukkitWorldPoolService service;
    private final BukkitWorldService worlds;
    private final Plugin owner;
    private final WorldPoolSettings settings;
    private final List<Slot> slots = new ArrayList<>();
    private final ArrayDeque<Request> requests = new ArrayDeque<>();
    private final List<Warmup> warmups = new ArrayList<>();
    private int nextIndex;
    private int minReady;
    private int maxWorlds;
    private long lastCreationFailure;
    private boolean retryCreation;
    private boolean aborted;
    private CompletableFuture<Void> shutdown;

    BukkitWorldPool(BukkitWorldPoolService service, BukkitWorldService worlds, Plugin owner, WorldPoolSettings settings) {
        this.service = service;
        this.worlds = worlds;
        this.owner = owner;
        this.settings = settings;
        minReady = settings.getMinReady();
        maxWorlds = settings.getMaxWorlds();
    }

    @Override
    public String getId() {
        return settings.getId();
    }

    @Override
    public CompletableFuture<WorldLease> acquire() {
        return enqueue(Long.MAX_VALUE);
    }

    @Override
    public CompletableFuture<WorldLease> acquire(Duration timeout) {
        service.checkThread();
        long nanos = nanos(timeout);
        if (nanos == 0) {
            return tryAcquire().map(CompletableFuture::completedFuture)
                    .orElseGet(() -> CompletableFuture.failedFuture(new TimeoutException("No ready world")));
        }
        return enqueue(nanos);
    }

    private CompletableFuture<WorldLease> enqueue(long timeoutNanos) {
        service.checkThread();
        if (shutdown != null) return CompletableFuture.failedFuture(new IllegalStateException("World pool closed"));
        removeExpiredRequests();
        if (requests.size() >= MAX_WAITERS) {
            return CompletableFuture.failedFuture(new IllegalStateException("World pool queue is full"));
        }
        var request = new Request(timeoutNanos);
        requests.addLast(request);
        serveRequests();
        return request.result;
    }

    @Override
    public Optional<WorldLease> tryAcquire() {
        service.checkThread();
        if (shutdown != null) return Optional.empty();
        removeExpiredRequests();
        serveRequests();
        Slot slot = requests.isEmpty() ? readySlot() : null;
        return slot == null ? Optional.empty() : Optional.of(lease(slot));
    }

    @Override
    public CompletableFuture<Void> warmup(int readyWorlds) {
        service.checkThread();
        if (shutdown != null || readyWorlds < 0 || readyWorlds > maxWorlds || warmups.size() >= MAX_WAITERS) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Cannot warm up pool to " + readyWorlds));
        }
        if (count(State.READY) >= readyWorlds) return CompletableFuture.completedFuture(null);
        var warmup = new Warmup(readyWorlds);
        warmups.add(warmup);
        return warmup.result;
    }

    @Override
    public void setMinReady(int amount) {
        service.checkThread();
        if (shutdown != null || amount < 0 || amount > maxWorlds) throw new IllegalArgumentException("Invalid reserve");
        minReady = amount;
    }

    @Override
    public void setMaxWorlds(int amount) {
        service.checkThread();
        if (shutdown != null || amount <= 0) throw new IllegalArgumentException("Invalid world limit");
        maxWorlds = amount;
        minReady = Math.min(minReady, amount);
        for (var warmup : List.copyOf(warmups)) {
            if (warmup.target > amount && warmups.remove(warmup)) {
                warmup.result.completeExceptionally(new IllegalStateException("World limit was reduced"));
            }
        }
    }

    @Override
    public WorldPoolStats getStats() {
        service.checkThread();
        var counts = new EnumMap<State, Integer>(State.class);
        for (Slot slot : slots) counts.merge(slot.state, 1, Integer::sum);
        return new WorldPoolStats(counts.getOrDefault(State.READY, 0), counts.getOrDefault(State.IN_USE, 0),
                counts.getOrDefault(State.RESETTING, 0), counts.getOrDefault(State.CREATING, 0),
                counts.getOrDefault(State.DELETING, 0), counts.getOrDefault(State.FAILED, 0),
                (int) requests.stream().filter(request -> !request.result.isDone()).count(), slots.size());
    }

    @Override
    public CompletableFuture<Void> shutdown() {
        service.checkThread();
        if (shutdown == null) {
            shutdown = new CompletableFuture<>();
            failWaiters(new IllegalStateException("World pool closed"));
            drain();
        }
        return shutdown.thenApply(ignored -> null);
    }

    boolean isTerminated() {
        return shutdown != null && slots.isEmpty();
    }

    void abort() {
        if (aborted) return;
        aborted = true;
        if (shutdown == null) shutdown = new CompletableFuture<>();
        var failure = new IllegalStateException("World pool owner disabled");
        failWaiters(failure);
        for (Slot slot : slots) {
            if (slot.lease == null) continue;
            if (slot.lease.result == null) slot.lease.result = new CompletableFuture<>();
            slot.lease.result.completeExceptionally(failure);
        }
        slots.clear();
        shutdown.completeExceptionally(failure);
    }

    void tick() {
        if (shutdown != null) {
            drain();
            return;
        }
        removeExpiredRequests();
        serveRequests();
        finishWarmups();
        if (shutdown != null) return;
        int target = Math.max(minReady, warmups.stream().mapToInt(warmup -> warmup.target).max().orElse(0));
        int ready = count(State.READY);
        long now = System.nanoTime();
        long idle = nanos(settings.getIdleTimeout());
        for (Slot slot : List.copyOf(slots)) {
            if (slot.state != State.READY) continue;
            if (slots.size() - count(State.DELETING) > maxWorlds || ready > target && now - slot.readySince >= idle) {
                ready--;
                delete(slot).exceptionally(failure -> null);
            }
        }
        if (shutdown != null || retryCreation && now - lastCreationFailure < RETRY_DELAY) return;
        int creating = count(State.CREATING);
        long demand = (long) target + requests.size() - ready - creating - count(State.RESETTING);
        int starts = (int) Math.min(demand, Math.min(maxWorlds - slots.size(),
                settings.getMaxConcurrentCreations() - creating));
        for (int i = 0; i < starts && shutdown == null; i++) {
            if (!createWorld()) break;
        }
    }

    private boolean createWorld() {
        Slot slot = new Slot();
        slots.add(slot);
        try {
            WorldSettings worldSettings = settings.getWorldFactory().apply(nextIndex);
            nextIndex = Math.incrementExact(nextIndex);
            if (shutdown != null) {
                slots.remove(slot);
                return false;
            }
            if (!worldSettings.isTemporary()) throw new IllegalArgumentException("Pool worlds must be temporary");
            if (worlds.get(worldSettings.getName()).isPresent()) throw new IllegalArgumentException("Pool world name is in use");
            var creation = worlds.create(owner, worldSettings);
            slot.instance = worlds.get(worldSettings.getName()).orElse(null);
            creation.whenComplete((world, failure) -> {
                if (aborted) return;
                if (failure != null) {
                    creationFailed(slot, failure);
                    return;
                }
                slot.instance = world;
                markReady(slot);
                if (shutdown != null) drain();
            });
            return true;
        } catch (RuntimeException failure) {
            creationFailed(slot, failure);
            return false;
        }
    }

    private void creationFailed(Slot slot, Throwable failure) {
        if (slot.instance != null && worlds.get(slot.instance.getId()).isPresent()) {
            delete(slot).exceptionally(cleanupFailure -> null);
        } else slots.remove(slot);
        retryCreation = true;
        lastCreationFailure = System.nanoTime();
        failWaiters(failure);
        if (shutdown != null) drain();
    }

    private void removeExpiredRequests() {
        var expired = new ArrayList<Request>();
        long now = System.nanoTime();
        requests.removeIf(request -> {
            if (request.result.isDone()) return true;
            if (now - request.started < request.timeout) return false;
            expired.add(request);
            return true;
        });
        expired.forEach(request -> request.result.completeExceptionally(new TimeoutException("World lease timed out")));
    }

    private void serveRequests() {
        while (shutdown == null && !requests.isEmpty()) {
            Slot slot = readySlot();
            if (slot == null) return;
            Request request = requests.removeFirst();
            if (request.result.isDone()) continue;
            Lease lease = lease(slot);
            if (!request.result.complete(lease)) {
                worlds.returnFromLease(slot.instance);
                slot.lease = null;
                slot.state = State.READY;
            }
        }
    }

    private Slot readySlot() {
        return slots.stream().filter(slot -> slot.state == State.READY).findFirst().orElse(null);
    }

    private Lease lease(Slot slot) {
        worlds.markLeased(slot.instance);
        slot.state = State.IN_USE;
        slot.lease = new Lease(slot);
        return slot.lease;
    }

    private void markReady(Slot slot) {
        slot.state = State.READY;
        slot.readySince = System.nanoTime();
        removeExpiredRequests();
        serveRequests();
        finishWarmups();
    }

    private void finishWarmups() {
        for (Warmup warmup : List.copyOf(warmups)) {
            if (warmup.result.isDone()) warmups.remove(warmup);
            else if (count(State.READY) >= warmup.target && warmups.remove(warmup)) warmup.result.complete(null);
        }
    }

    private void failWaiters(Throwable failure) {
        var waiting = List.copyOf(requests);
        var warming = List.copyOf(warmups);
        requests.clear();
        warmups.clear();
        waiting.forEach(request -> request.result.completeExceptionally(failure));
        warming.forEach(warmup -> warmup.result.completeExceptionally(failure));
    }

    private CompletableFuture<Void> delete(Slot slot) {
        slot.state = State.DELETING;
        return worlds.delete(slot.instance).whenComplete((ignored, failure) -> {
            if (aborted) return;
            if (failure == null) slots.remove(slot);
            else {
                slot.state = State.FAILED;
                slot.failure = failure;
                if (slots.stream().allMatch(entry -> entry.state == State.FAILED)) failWaiters(failure);
                owner.getLogger().warning("Could not delete pooled world " + slot.instance.getName() + ": " + failure.getMessage());
            }
            completeShutdown();
        });
    }

    private void drain() {
        if (aborted) return;
        for (Slot slot : List.copyOf(slots)) {
            if (slot.state == State.READY) delete(slot).exceptionally(failure -> null);
        }
        completeShutdown();
    }

    private void completeShutdown() {
        if (shutdown == null) return;
        if (slots.isEmpty()) shutdown.complete(null);
        else if (slots.stream().allMatch(slot -> slot.state == State.FAILED)) {
            shutdown.completeExceptionally(slots.get(0).failure);
        }
    }

    private int count(State state) {
        return (int) slots.stream().filter(slot -> slot.state == state).count();
    }

    private static long nanos(Duration duration) {
        if (duration.isNegative()) throw new IllegalArgumentException("Negative timeout");
        try {
            return duration.toNanos();
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }

    private final class Slot {
        private State state = State.CREATING;
        private WorldInstance instance;
        private Lease lease;
        private long readySince;
        private Throwable failure;
    }

    private static final class Request {
        private final CompletableFuture<WorldLease> result = new CompletableFuture<>();
        private final long started = System.nanoTime();
        private final long timeout;

        private Request(long timeout) {
            this.timeout = timeout;
        }
    }

    private static final class Warmup {
        private final CompletableFuture<Void> result = new CompletableFuture<>();
        private final int target;

        private Warmup(int target) {
            this.target = target;
        }
    }

    private final class Lease implements WorldLease {
        private final UUID id = UUID.randomUUID();
        private final Slot slot;
        private CompletableFuture<Void> result;
        private boolean discarded;

        private Lease(Slot slot) {
            this.slot = slot;
        }

        @Override public UUID getId() { return id; }
        @Override public WorldInstance getInstance() { return slot.instance; }
        @Override public boolean isReleased() { return result != null; }

        @Override
        public World getWorld() {
            service.checkThread();
            if (isReleased()) throw new IllegalStateException("World lease is released");
            return slot.instance.requireWorld();
        }

        @Override public CompletableFuture<Void> release() { return finish(false); }
        @Override public CompletableFuture<Void> discard() { return finish(true); }

        private CompletableFuture<Void> finish(boolean discard) {
            service.checkThread();
            if (result != null) {
                if (discard != discarded) return CompletableFuture.failedFuture(new IllegalStateException("Lease already closed"));
                return result.thenApply(ignored -> null);
            }
            if (!getWorld().getPlayers().isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException("World still has players"));
            }
            discarded = discard;
            result = new CompletableFuture<>();
            slot.lease = null;
            if (discard || shutdown != null || slots.size() - count(State.DELETING) > maxWorlds) {
                worlds.returnFromLease(slot.instance);
                delete(slot).whenComplete((ignored, failure) -> complete(failure));
            } else {
                slot.state = State.RESETTING;
                worlds.resetLeased(slot.instance, settings.getResetPlan()).whenComplete((ignored, failure) -> {
                    if (aborted) {
                        complete(new IllegalStateException("World pool owner disabled"));
                    } else if (failure != null) {
                        delete(slot).whenComplete((deleted, cleanupFailure) -> complete(failure));
                    } else {
                        markReady(slot);
                        if (shutdown != null) drain();
                        complete(null);
                    }
                });
            }
            return result.thenApply(ignored -> null);
        }

        private void complete(Throwable failure) {
            if (failure == null) result.complete(null);
            else result.completeExceptionally(failure);
        }
    }
}
