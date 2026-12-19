package com.ontadev.libs.lifecycle;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Level;

/** Вызывает только заявленные плагином операции, не выгружая его из Bukkit. */
public final class PluginLifecycle {
    private final JavaPlugin owner;
    private final Set<Plugin> running = Collections.newSetFromMap(new IdentityHashMap<>());

    public PluginLifecycle(JavaPlugin owner) {
        this.owner = Objects.requireNonNull(owner);
    }

    public boolean canReload(Plugin plugin) {
        return plugin instanceof ReloadablePlugin && plugin.isEnabled();
    }

    public boolean canRestart(Plugin plugin) {
        return restartBlocker(plugin).isEmpty();
    }

    public String reload(String exactPluginName) {
        return execute(exactPluginName, false);
    }

    public String restart(String exactPluginName) {
        return execute(exactPluginName, true);
    }

    private String execute(String name, boolean restart) {
        if (!owner.getServer().isPrimaryThread()) {
            return "Операцию можно запустить только в основном потоке.";
        }

        Plugin plugin = findUnique(owner.getServer().getPluginManager(), name);
        if (plugin == null) {
            return "Укажи точное имя зарегистрированного плагина.";
        }
        if (!plugin.isEnabled()) {
            return "Плагин " + plugin.getName() + " выключен.";
        }

        if (restart) {
            String blocker = restartBlocker(plugin);
            if (!blocker.isEmpty()) {
                return blocker;
            }
        } else if (!(plugin instanceof ReloadablePlugin)) {
            return "Плагин " + plugin.getName() + " не поддерживает reload через Libs.";
        }

        if (!running.add(plugin)) {
            return "Операция для " + plugin.getName() + " уже выполняется.";
        }

        try {
            if (restart) {
                ((RestartablePlugin) plugin).restartPlugin();
            } else {
                ((ReloadablePlugin) plugin).reloadPlugin();
            }

            if (!plugin.isEnabled()) {
                return "Плагин " + plugin.getName() + " выключился во время операции. Проверь консоль.";
            }

            return restart ? "Внутренние службы " + plugin.getName()
                    + " перезапущены без выгрузки плагина. Новый JAR не применён."
                    : "Настройки " + plugin.getName() + " перечитаны. JAR не менялся.";
        } catch (Exception | LinkageError failure) {
            String action = restart ? "restart" : "reload";
            owner.getLogger().log(Level.WARNING, "Не выполнен " + action + " для " + plugin.getName(), failure);
            return "Не удалось выполнить " + action + " для " + plugin.getName() + ". Подробности в консоли.";
        } finally {
            running.remove(plugin);
        }
    }

    private String restartBlocker(Plugin plugin) {
        if (plugin == owner) {
            return "OntaDev_Libs перезапускается только вместе с сервером.";
        }
        if (!(plugin instanceof RestartablePlugin) || !plugin.isEnabled()) {
            return "Плагин не поддерживает перезапуск внутренних служб через Libs.";
        }

        try {
            List<String> dependents = enabledDependents(plugin);
            if (!dependents.isEmpty()) {
                return "Перезапуск недоступен: от плагина зависят " + String.join(", ", dependents) + ".";
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return "Не удалось проверить зависимости. Перезапуск отменён.";
        }

        return "";
    }

    private List<String> enabledDependents(Plugin target) throws ReflectiveOperationException {
        DependencyMetadata metadata = new DependencyMetadata();
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.add(target.getName());
        names.addAll(target.getDescription().getProvides());
        names.addAll(metadata.read(target, metadata.provides));

        List<String> result = new ArrayList<>();
        for (Plugin plugin : owner.getServer().getPluginManager().getPlugins()) {
            if (plugin != target && plugin.isEnabled() && dependsOn(plugin, names, metadata)) {
                result.add(plugin.getName());
            }
        }

        result.sort(String.CASE_INSENSITIVE_ORDER);
        return result;
    }

    private boolean dependsOn(Plugin plugin, Set<String> names, DependencyMetadata metadata)
            throws ReflectiveOperationException {
        var description = plugin.getDescription();
        return description.getDepend().stream().anyMatch(names::contains)
                || description.getSoftDepend().stream().anyMatch(names::contains)
                || metadata.read(plugin, metadata.hard).stream().anyMatch(names::contains)
                || metadata.read(plugin, metadata.soft).stream().anyMatch(names::contains)
                || metadata.readNativeDependencies(plugin).stream().anyMatch(names::contains);
    }

    private Plugin findUnique(PluginManager manager, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }

        Plugin result = null;
        for (Plugin plugin : manager.getPlugins()) {
            if (plugin.getName().equalsIgnoreCase(name)) {
                if (result != null) {
                    return null;
                }
                result = plugin;
            }
        }

        return result;
    }

    private static final class DependencyMetadata {
        private final Method provider;
        private final Method hard;
        private final Method soft;
        private final Method provides;

        private DependencyMetadata() throws NoSuchMethodException {
            Method paperMeta;
            try {
                paperMeta = Plugin.class.getMethod("getPluginMeta");
            } catch (NoSuchMethodException legacy) {
                paperMeta = null;
            }

            provider = paperMeta;
            if (provider == null) {
                hard = null;
                soft = null;
                provides = null;
            } else {
                Class<?> type = provider.getReturnType();
                hard = type.getMethod("getPluginDependencies");
                soft = type.getMethod("getPluginSoftDependencies");
                provides = type.getMethod("getProvidedPlugins");
            }
        }

        private List<String> readNativeDependencies(Plugin plugin) throws ReflectiveOperationException {
            if (provider == null) {
                return List.of();
            }

            Object metadata = Objects.requireNonNull(provider.invoke(plugin));
            if (metadata instanceof PluginDescriptionFile) {
                return List.of();
            }

            // Списки PluginMeta пропускают зависимости с join-classpath: false.
            List<String> names = new ArrayList<>();
            for (String phase : List.of("getServerDependencies", "getBootstrapDependencies")) {
                Method method = metadata.getClass().getMethod(phase);
                Map<?, ?> entries = (Map<?, ?>) Objects.requireNonNull(method.invoke(metadata));
                for (Object name : entries.keySet()) {
                    names.add((String) name);
                }
            }

            return names;
        }

        private List<String> read(Plugin plugin, Method method) throws ReflectiveOperationException {
            if (provider == null) {
                return List.of();
            }

            Object metadata = Objects.requireNonNull(provider.invoke(plugin));
            List<?> entries = (List<?>) Objects.requireNonNull(method.invoke(metadata));
            List<String> names = new ArrayList<>(entries.size());
            for (Object entry : entries) {
                names.add((String) entry);
            }
            return names;
        }
    }
}
