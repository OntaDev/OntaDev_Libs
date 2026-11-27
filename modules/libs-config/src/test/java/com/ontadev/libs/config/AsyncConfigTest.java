package com.ontadev.libs.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class AsyncConfigTest {
    @TempDir Path directory;

    public static class Config extends YamlConfig {
        String value = "initial";
        public String getFileName() { return "async"; }
    }

    @Test
    void savesAreNonBlockingSnapshotsWrittenInOrder() throws Exception {
        CountDownLatch occupied = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (YamlConfigLoader loader = new YamlConfigLoader(directory, null)) {
            Config config = loader.loadFromClass(Config.class);
            var workerField = YamlConfigLoader.class.getDeclaredField("ioExecutor");
            workerField.setAccessible(true);
            Executor worker = (Executor) workerField.get(loader);
            CompletableFuture<Void> blocker = CompletableFuture.runAsync(() -> {
                occupied.countDown();
                try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException error) { throw new RuntimeException(error); }
            }, worker);
            assertTrue(occupied.await(5, TimeUnit.SECONDS));
            try {
                config.value = "first";
                CompletableFuture<Void> first = config.saveAsync();
                CompletableFuture<String> firstOnDisk = first.thenApply(ignored -> {
                    try { return Files.readString(config.getFile()); }
                    catch (Exception error) { throw new RuntimeException(error); }
                });
                config.value = "second";
                CompletableFuture.runAsync(config::save).get(1, TimeUnit.SECONDS);
                config.value = "later-mutation";
                assertFalse(first.isDone());
                assertTrue(Files.readString(config.getFile()).contains("initial"));
                release.countDown();
                assertTrue(firstOnDisk.get(5, TimeUnit.SECONDS).contains("first"));
                loader.flushAsync().get(5, TimeUnit.SECONDS);
                String saved = Files.readString(config.getFile());
                assertTrue(saved.contains("second"));
                assertFalse(saved.contains("later-mutation"));
                blocker.get(5, TimeUnit.SECONDS);
            } finally { release.countDown(); }
        }
    }

    @Test
    void reloadCompletesOnlyAfterApplyingOnOwnerExecutor() throws Exception {
        BlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
        try (YamlConfigLoader loader = new YamlConfigLoader(directory, null, callbacks::add)) {
            Config config = loader.loadFromClass(Config.class);
            Files.writeString(config.getFile(), "value: reloaded\n");
            CompletableFuture<Void> reload = config.reloadAsync();
            Runnable apply = callbacks.poll(5, TimeUnit.SECONDS);
            assertNotNull(apply);
            assertEquals("initial", config.value);
            assertFalse(reload.isDone());
            apply.run();
            reload.get(5, TimeUnit.SECONDS);
            assertEquals("reloaded", config.value);
        }
    }

    @Test
    void failedReadPreservesStateAndFailedWriteIsReported() throws Exception {
        try (YamlConfigLoader loader = new YamlConfigLoader(directory, null)) {
            Config config = loader.loadFromClass(Config.class);
            Files.writeString(config.getFile(), "value: [broken\n");
            assertThrows(ExecutionException.class, () -> config.reloadAsync().get(5, TimeUnit.SECONDS));
            assertEquals("initial", config.value);
            Files.delete(config.getFile());
            Files.createDirectory(config.getFile());
            assertThrows(ExecutionException.class, () -> config.saveAsync().get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void shutdownDrainsWritesCancelsPendingApplyAndRejectsNewWork() throws Exception {
        BlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
        YamlConfigLoader loader = new YamlConfigLoader(directory, null, callbacks::add);
        Config config = loader.loadFromClass(Config.class);
        Files.writeString(config.getFile(), "value: reloaded\n");
        CompletableFuture<Void> reload = config.reloadAsync();
        Runnable apply = callbacks.poll(5, TimeUnit.SECONDS);
        assertNotNull(apply);
        config.value = "last-save";
        CompletableFuture<Void> save = config.saveAsync();
        loader.close();
        assertTrue(save.isDone());
        assertTrue(Files.readString(config.getFile()).contains("last-save"));
        assertTrue(reload.isCompletedExceptionally());
        apply.run();
        assertEquals("last-save", config.value);
        assertTrue(config.saveAsync().isCompletedExceptionally());
    }
}
