package com.ontadev.libs.util;

import org.bukkit.Server;
import org.bukkit.plugin.Plugin;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/** В основном потоке выполняет задачу сразу, из фонового потока передаёт её планировщику Bukkit. */
public final class MainThreadExecutor implements Executor {
    private final Plugin plugin;
    private final Server server;

    public MainThreadExecutor(Plugin plugin) {
        this.plugin = Objects.requireNonNull(plugin);
        this.server = plugin.getServer();
    }

    @Override
    public void execute(Runnable task) {
        Objects.requireNonNull(task);
        if (server.isPrimaryThread()) task.run();
        else executeDeferred(task);
    }

    /** Откладывает задачу даже при вызове из основного потока. */
    public void executeDeferred(Runnable task) {
        server.getScheduler().runTask(plugin, Objects.requireNonNull(task));
    }

    /** Ошибки запуска и выполнения передаются в Future. */
    public <T> CompletableFuture<T> submit(Supplier<T> task) {
        Objects.requireNonNull(task);
        try {
            return CompletableFuture.supplyAsync(task, this);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }
}
