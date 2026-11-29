package com.ontadev.libs.multiverse.schematic;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Загружает схематики в фоновом потоке и кеширует их по абсолютному нормализованному пути. */
public final class SchematicService implements AutoCloseable {
    private static final long CACHE_LIMIT = 64L * 1024 * 1024;
    private final Map<Path, Schematic> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Path, CompletableFuture<Schematic>> pending = new LinkedHashMap<>();
    private final SpongeSchematicReader reader = new SpongeSchematicReader();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), job -> {
                Thread thread = new Thread(job, "OntaDev-Schematic");
                thread.setDaemon(true);
                return thread;
            });
    private boolean closed;

    public CompletableFuture<Schematic> load(Path path) {
        return submit(path, false);
    }

    public CompletableFuture<Schematic> reload(Path path) {
        return submit(path, true);
    }

    private synchronized CompletableFuture<Schematic> submit(Path path, boolean reload) {
        Path key = path.toAbsolutePath().normalize();
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Schematic service closed"));
        Schematic cached = cache.get(key);
        if (!reload && cached != null) return CompletableFuture.completedFuture(cached);
        CompletableFuture<Schematic> active = pending.get(key);
        if (active != null) return active.thenApply(schematic -> schematic);
        CompletableFuture<Schematic> result = new CompletableFuture<>();
        pending.put(key, result);
        try {
            executor.execute(() -> read(key, result));
        } catch (RuntimeException failure) {
            pending.remove(key);
            result.completeExceptionally(failure);
        }
        return result.thenApply(schematic -> schematic);
    }

    private void read(Path key, CompletableFuture<Schematic> result) {
        try {
            Schematic schematic = reader.read(key);
            synchronized (this) {
                if (!pending.remove(key, result)) return;
                cache.put(key, schematic);
                long bytes = cache.values().stream().mapToLong(Schematic::estimatedBytes).sum();
                var entries = cache.values().iterator();
                while (bytes > CACHE_LIMIT) {
                    bytes -= entries.next().estimatedBytes();
                    entries.remove();
                }
            }
            result.complete(schematic);
        } catch (IOException | RuntimeException failure) {
            synchronized (this) {
                pending.remove(key, result);
            }
            result.completeExceptionally(failure);
        }
    }

    public synchronized boolean invalidate(Path path) {
        Path key = path.toAbsolutePath().normalize();
        CompletableFuture<Schematic> active = pending.remove(key);
        boolean removed = cache.remove(key) != null;
        if (active != null) active.cancel(false);
        return removed || active != null;
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        executor.shutdownNow();
        var jobs = java.util.List.copyOf(pending.values());
        pending.clear();
        cache.clear();
        jobs.forEach(job -> job.cancel(false));
    }
}
