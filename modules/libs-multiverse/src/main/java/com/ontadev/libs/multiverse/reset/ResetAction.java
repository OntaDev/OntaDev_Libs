package com.ontadev.libs.multiverse.reset;

import java.util.concurrent.CompletableFuture;

/** Действие восстановления, запускаемое в основном потоке Bukkit. */
@FunctionalInterface
public interface ResetAction {
    CompletableFuture<Void> reset(ResetContext context);
}
