package com.ontadev.libs.multiverse.pool;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Выдаёт временные миры в аренду. Вызывать из основного потока Bukkit. */
public interface WorldPool {
    String getId();
    CompletableFuture<WorldLease> acquire();
    CompletableFuture<WorldLease> acquire(Duration timeout);
    Optional<WorldLease> tryAcquire();
    CompletableFuture<Void> warmup(int readyWorlds);
    void setMinReady(int amount);
    void setMaxWorlds(int amount);
    WorldPoolStats getStats();

    /** Закрывает очередь и ждёт возврата активных аренд. */
    CompletableFuture<Void> shutdown();
}
