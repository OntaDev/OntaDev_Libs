// OntaDev_Libs Plugin
// Авторские права (c) 2026 OntaDev
// Лицензия: MIT

package com.ontadev.libs.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.reflect.TypeToken;
import lombok.extern.slf4j.Slf4j;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;

/**
 * Загружает и кеширует YAML-конфиги, сохраняя комментарии при записи.
 * Новые файлы копируются из ресурсов либо генерируются из значений класса.
 */
@Slf4j
@SuppressWarnings("unused")
public class YamlConfigLoader implements AutoCloseable {
    private volatile Thread ioThread;
    private volatile boolean closed;
    private final java.util.Set<CompletableFuture<?>> reloads = ConcurrentHashMap.newKeySet();
    private final ExecutorService ioExecutor = new java.util.concurrent.ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new java.util.concurrent.ArrayBlockingQueue<>(1024), task -> {
        Thread thread = new Thread(task, "ontadev-config-io");
        thread.setDaemon(true);
        ioThread = thread;
        return thread;
    });
    private final Executor applyExecutor;
    private final Gson gson;
    private final Path dataDirectory;
    private final Yaml yaml;
    private final CommentPreservingYaml preservingYaml = new CommentPreservingYaml();
    private final TypeToken<Map<String, Object>> mapToken = new TypeToken<>() {};
    private final Map<String, YamlConfig> cacheConfigs = new ConcurrentHashMap<>();

    /**
     * Создаёт загрузчик и при необходимости каталог для конфигов.
     *
     * @param dataDirectory каталог YAML-файлов
     * @param adapters адаптеры Gson по типам; null означает отсутствие адаптеров
     * @throws RuntimeException если создать каталог не удалось
     */
    public YamlConfigLoader(Path dataDirectory, Map<Class<?>, Object> adapters) {
        this(dataDirectory, adapters, Runnable::run);
    }

    /** applyExecutor must dispatch reload application to the owning plugin's main thread. */
    public YamlConfigLoader(Path dataDirectory, Map<Class<?>, Object> adapters, Executor applyExecutor) {
        this.applyExecutor = java.util.Objects.requireNonNull(applyExecutor);
        this.dataDirectory = dataDirectory;

        if (!Files.exists(dataDirectory)) {
            try {
                Files.createDirectories(dataDirectory);
            } catch (IOException e) {
                log.error("Failed to create directory {}", dataDirectory.toAbsolutePath(), e);
                throw new RuntimeException("Could not initialize config directory", e);
            }
        }

        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(2);
        options.setPrettyFlow(true);
        this.yaml = new Yaml(options);

        GsonBuilder builder = new GsonBuilder()
                .setPrettyPrinting()
                .excludeFieldsWithModifiers(Modifier.TRANSIENT, Modifier.STATIC);

        if (adapters != null) {
            adapters.forEach(builder::registerTypeAdapter);
        }

        this.gson = builder.create();
    }

    /**
     * Сохраняет значения привязанного к файлу конфига.
     * Существующие комментарии и неизвестные ключи сохраняются;
     * аннотации {@link Comment} повторно не применяются.
     *
     * @param instance конфиг с назначенным путём файла
     * @throws RuntimeException если записать файл не удалось
     */
    public void saveConfig(YamlConfig instance) {
        saveConfig(instance, false);
    }

    private void saveConfig(YamlConfig instance, boolean generateComments) {
        if (Thread.currentThread() == ioThread) throw new IllegalStateException("Use saveConfigAsync from I/O callbacks");
        await(enqueueSave(instance, generateComments));
    }

    /** Captures values on the caller thread, then writes them in submission order. */
    public CompletableFuture<Void> saveConfigAsync(YamlConfig instance) {
        return enqueueSave(instance, false);
    }

    private CompletableFuture<Void> enqueueSave(YamlConfig instance, boolean generateComments) {
        final Path file = instance.getFile();
        if (file == null) return failed(new IllegalStateException("Config is not attached to a file"));
        final Map<String, Object> snapshot;
        try {
            snapshot = gson.fromJson(gson.toJsonTree(instance), mapToken.getType());
        } catch (Exception e) {
            return failed(e);
        }
        return submitIo(() -> {
            preservingYaml.save(file, snapshot, generateComments ? instance : null);
            return null;
        });
    }

    private <T> CompletableFuture<T> submitIo(Callable<T> action) {
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            ioExecutor.execute(() -> {
                try { result.complete(action.call()); }
                catch (Throwable error) { result.completeExceptionally(error); }
            });
        } catch (java.util.concurrent.RejectedExecutionException error) {
            result.completeExceptionally(error);
        }
        return result;
    }

    private static <T> CompletableFuture<T> failed(Exception error) {
        CompletableFuture<T> result = new CompletableFuture<>();
        result.completeExceptionally(error);
        return result;
    }

    private <T> T await(CompletableFuture<T> future) {
        if (Thread.currentThread() == ioThread) throw new IllegalStateException("Use async config APIs from I/O callbacks");
        try { return future.join(); }
        catch (CompletionException e) { throw new RuntimeException("Config I/O failed", e.getCause()); }
    }

    /**
     * Перечитывает файл, обновляя существующий экземпляр конфига.
     * Ошибки чтения и десериализации не изменяют его текущие значения.
     *
     * @param instance конфиг, который нужно обновить
     * @param <T> тип конфига
     * @throws IllegalStateException если конфиг не привязан к файлу
     * @throws RuntimeException если чтение или десериализация завершились ошибкой
     */
    public <T extends YamlConfig> void reloadConfig(T instance) {
        if (Thread.currentThread() == ioThread) throw new IllegalStateException("Use reloadConfigAsync from I/O callbacks");
        if (instance.getFile() == null) throw new IllegalStateException("Config is not attached to a file");
        applyReload(instance, await(readConfigAsync(instance)));
    }

    /** Reads off-thread; completes after deserialization and application on applyExecutor. */
    public <T extends YamlConfig> CompletableFuture<Void> reloadConfigAsync(T instance) {
        if (closed) return failed(new IllegalStateException("Config loader is closed"));
        CompletableFuture<Void> result = readConfigAsync(instance).thenAcceptAsync(json -> {
            if (closed) throw new IllegalStateException("Config loader is closed");
            applyReload(instance, json);
        }, applyExecutor);
        reloads.add(result);
        result.whenComplete((ignored, error) -> reloads.remove(result));
        if (closed) result.completeExceptionally(new IllegalStateException("Config loader is closed"));
        return result;
    }

    private CompletableFuture<JsonElement> readConfigAsync(YamlConfig instance) {
        Path file = instance.getFile();
        if (file == null) return failed(new IllegalStateException("Config is not attached to a file"));
        return submitIo(() -> {
            try (Reader reader = Files.newBufferedReader(file)) {
                synchronized (yaml) {
                    return gson.toJsonTree(yaml.load(reader));
                }
            }
        });
    }

    private void applyReload(YamlConfig instance, JsonElement json) {
        YamlConfig loaded = gson.fromJson(json, instance.getClass());
        if (loaded == null) throw new IllegalArgumentException("Config must contain a YAML object");
        loaded.setFile(instance.getFile());
        loaded.setConfigLoader(this);
        instance.applyFrom(loaded);
    }

    /**
     * Загружает конфиг или возвращает ранее кешированный экземпляр по имени файла.
     * Класс должен иметь конструктор без аргументов.
     *
     * <p>Если файла нет, ресурс с тем же именем копируется без изменений.
     * Если ресурса нет, файл генерируется из значений класса с комментариями
     * {@link Comment}. Для существующих файлов аннотация не применяется.</p>
     *
     * @param type класс конфига
     * @param <T> тип конфига
     * @return привязанный к файлу экземпляр
     * @throws RuntimeException если создать или загрузить конфиг не удалось
     */
    public <T extends YamlConfig> T loadFromClass(Class<T> type) {
        try {
            T instance = createEmptyInstance(type);
            String fileName = normalize(instance.getFileName());

            if (cacheConfigs.containsKey(fileName)) {
                return type.cast(cacheConfigs.get(fileName));
            }

            Path file = dataDirectory.resolve(fileName);
            instance.setFile(file);
            instance.setConfigLoader(this);

            if (!Files.exists(file)) {
                handleMissingFile(file, fileName, instance);
                cacheConfigs.put(fileName, instance);
                return instance;
            }

            try (Reader reader = Files.newBufferedReader(file)) {
                Object rawYaml;
                synchronized (yaml) { rawYaml = yaml.load(reader); }
                JsonElement jsonFromYaml = gson.toJsonTree(rawYaml);

                T loadedInstance = gson.fromJson(jsonFromYaml, type);

                loadedInstance.setFile(file);
                loadedInstance.setConfigLoader(this);

                Map<?, ?> rawData = rawYaml instanceof Map<?, ?> ? (Map<?, ?>) rawYaml : null;
                if (applyDefaultsFromClass(loadedInstance, rawData)) {
                    saveConfig(loadedInstance);
                    log.debug("Config {} updated with new default values.", fileName);
                }

                cacheConfigs.put(fileName, loadedInstance);
                return loadedInstance;
            }

        } catch (Exception e) {
            log.error("Failed to load config class: {}", type.getSimpleName(), e);
            throw new RuntimeException(e);
        }
    }

    private <T extends YamlConfig> void handleMissingFile(Path file, String fileName, T instance) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(fileName)) {
            if (in != null) {
                await(submitIo(() -> { Files.copy(in, file); return null; }));
            } else {
                saveConfig(instance, true);
            }
        }
    }

    private <T> T createEmptyInstance(Class<T> type) throws Exception {
        Constructor<T> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private boolean applyDefaultsFromClass(Object instance, Map<?, ?> rawData) {
        if (rawData == null) return false;
        boolean updated = false;

        for (Field field : instance.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())) continue;

            if (!rawData.containsKey(field.getName())) {
                updated = true;
                break;
            }
        }
        return updated;
    }

    /**
     * Сохраняет все кешированные конфиги.
     *
     * @throws RuntimeException при первой ошибке сохранения;
     *         оставшиеся конфиги могут остаться несохранёнными
     */
    public void saveAll() {
        cacheConfigs.values().forEach(this::saveConfig);
    }

    /** Completes when all previously submitted file operations have finished. */
    public CompletableFuture<Void> flushAsync() {
        return submitIo(() -> null);
    }

    public CompletableFuture<Void> saveAllAsync() {
        return CompletableFuture.allOf(cacheConfigs.values().stream()
                .map(this::saveConfigAsync).toArray(CompletableFuture[]::new));
    }

    /** Drains accepted writes before releasing the worker. Does not wait for main-thread callbacks. */
    @Override
    public void close() {
        closed = true;
        reloads.forEach(future -> future.completeExceptionally(new IllegalStateException("Config loader is closed")));
        ioExecutor.shutdown();
        if (Thread.currentThread() == ioThread) return;
        try {
            if (!ioExecutor.awaitTermination(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out draining config I/O");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted draining config I/O", e);
        }
    }

    private String normalize(String name) {
        return name.endsWith(".yml") ? name : name + ".yml";
    }
}
