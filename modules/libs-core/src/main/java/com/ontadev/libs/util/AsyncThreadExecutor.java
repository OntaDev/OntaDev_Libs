package com.ontadev.libs.util;

import org.bukkit.plugin.Plugin;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadFactory;
import java.util.function.Supplier;

/**
 * По умолчанию использует асинхронный планировщик Bukkit.
 */
public final class AsyncThreadExecutor implements Executor {
    private final Executor executor;

    public AsyncThreadExecutor(Plugin plugin) {
        Objects.requireNonNull(plugin);
        this.executor = task -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin, task);
    }

    /**
     * Вызывающий код управляет жизненным циклом переданного исполнителя.
     */
    public AsyncThreadExecutor(Executor executor) {
        this.executor = Objects.requireNonNull(executor);
    }

    /**
     * Запускает каждую задачу в новом потоке из указанной фабрики.
     */
    public static AsyncThreadExecutor forThreads(ThreadFactory factory) {
        Objects.requireNonNull(factory);
        return new AsyncThreadExecutor(task -> Objects.requireNonNull(factory.newThread(task)).start());
    }

    @Override
    public void execute(Runnable task) {
        executor.execute(Objects.requireNonNull(task));
    }

    /**
     * Ошибки запуска и выполнения передаются в Future.
     */
    public <T> CompletableFuture<T> submit(Supplier<T> task) {
        Objects.requireNonNull(task);
        try {
            return CompletableFuture.supplyAsync(task, this);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }
}
