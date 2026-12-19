package com.ontadev.libs.installer;

import org.bukkit.Bukkit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.EventHandler;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import com.ontadev.libs.item.PlayerHeadModel;
import com.ontadev.libs.lifecycle.PluginLifecycle;
import com.ontadev.libs.message.Message;
import com.ontadev.libs.message.Placeholders;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Collectors;

public final class PluginInstaller implements Listener, AutoCloseable {
    private static final String PERMISSION = "ontadev.libs.installer";
    private static final String LIFECYCLE_PERMISSION = "ontadev.libs.installer.lifecycle";
    private static final String STAGE_UPDATE_PERMISSION = "ontadev.libs.installer.update";
    private static final String UPDATE_PERMISSION = "ontadev.libs.installer.updates";
    private static final int REFRESH_SLOT = 50;
    private static final int PAGE_SIZE = 28;
    private static final String TITLE = "Плагины OntaDev";
    private static final String MARKET = "Каталог плагинов";
    private static final String INSTALLED = "Мои плагины";

    private enum View {
        MARKET, ALL, INSTALLED
    }

    private final JavaPlugin owner;
    private final PluginLifecycle lifecycle;
    private final Path plugins;
    private final Path data;
    private final Path artifacts;
    private final Map<String, PluginDescriptionFile> failures = new HashMap<>();
    private final ExecutorService catalogWorker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "OntaDev-Libs-Catalog");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "OntaDev-Libs-Installer");
        thread.setDaemon(true);
        return thread;
    });

    private final AtomicReference<Path> pending = new AtomicReference<>();
    private volatile boolean closed;
    private boolean busy;
    private boolean refreshing;
    private boolean menuEnabled;
    private long nextRefresh = System.nanoTime();
    private BukkitTask refreshTimer;
    private Snapshot snapshot = new Snapshot(Map.of(), List.of(), null, false, false);
    private Map<String, String> notices;

    private PluginInstaller(JavaPlugin owner) {
        this.owner = owner;
        this.lifecycle = new PluginLifecycle(owner);
        data = owner.getDataFolder().toPath();
        plugins = data.getParent();
        artifacts = data.resolve("installer-artifacts");
    }

    public static PluginInstaller register(JavaPlugin owner) {
        PluginInstaller installer = new PluginInstaller(owner);
        if (!Files.exists(installer.data.resolve("installer.yml"))) {
            owner.saveResource("installer.yml", false);
        }
        owner.getCommand("ontaplugins").setExecutor((sender, command, label, args) -> installer.open(sender));
        var libs = owner.getCommand("libs");
        libs.setExecutor((sender, command, label, args) -> installer.onLibsCommand(sender, label, args));
        libs.setTabCompleter((sender, command, alias, args) -> installer.completeLibsCommand(sender, args));
        installer.menuEnabled = installer.setting("enabled");
        owner.getServer().getPluginManager().registerEvents(installer, owner);
        installer.refreshTimer = owner.getServer().getScheduler().runTaskTimer(owner, () -> {
            if (System.nanoTime() - installer.nextRefresh >= 0) {
                installer.refresh();
            }
        }, 1, 20);
        return installer;
    }

    private boolean onLibsCommand(CommandSender sender, String label, String[] args) {
        if (args.length == 0) {
            return open(sender);
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        String permission = managementPermission(action);
        if (permission == null) {
            return open(sender, args);
        }
        if (!sender.hasPermission(PERMISSION) || !sender.hasPermission(permission)) {
            sender.sendMessage("У тебя нет прав на эту команду.");
            return true;
        }
        if (args.length != 2) {
            sender.sendMessage("Использование: /" + label + " " + action + " <плагин>");
            return true;
        }
        String pluginName = args[1];
        switch (action) {
            case "reload":
                sender.sendMessage(lifecycle.reload(pluginName));
                break;
            case "restart":
                sender.sendMessage(lifecycle.restart(pluginName));
                break;
            case "update":
                stageUpdate(sender, pluginName);
                break;
            default:
                throw new IllegalStateException(action);
        }
        return true;
    }

    private List<String> completeLibsCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            return List.of();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> names = new ArrayList<>(List.of("market", "installed"));
            if (!prefix.isEmpty()) {
                names.addAll(List.of("shop", "my"));
            }
            if (sender.hasPermission(LIFECYCLE_PERMISSION)) {
                names.addAll(List.of("reload", "restart"));
            }
            if (sender.hasPermission(STAGE_UPDATE_PERMISSION)) {
                names.add("update");
            }
            return names.stream().filter(name -> name.startsWith(prefix)).collect(Collectors.toList());
        }
        if (args.length != 2) {
            return List.of();
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        String permission = managementPermission(action);
        if (permission == null || !sender.hasPermission(permission)) {
            return List.of();
        }
        String prefix = args[1].toLowerCase(Locale.ROOT);
        return java.util.Arrays.stream(owner.getServer().getPluginManager().getPlugins())
                .filter(plugin -> plugin.getName().toLowerCase(Locale.ROOT).startsWith(prefix))
                .filter(plugin -> supportsManagement(action, plugin))
                .map(Plugin::getName)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .collect(Collectors.toList());
    }

    private boolean supportsManagement(String action, Plugin plugin) {
        switch (action) {
            case "reload":
                return lifecycle.canReload(plugin);
            case "restart":
                return lifecycle.canRestart(plugin);
            case "update":
                return owned(plugin.getDescription());
            default:
                return false;
        }
    }

    private static String managementPermission(String action) {
        switch (action) {
            case "reload":
            case "restart":
                return LIFECYCLE_PERMISSION;
            case "update":
                return STAGE_UPDATE_PERMISSION;
            default:
                return null;
        }
    }

    private boolean open(CommandSender sender) {
        return open(sender, new String[0]);
    }

    private boolean open(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            sender.sendMessage("У тебя нет доступа к меню плагинов.");
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage("Меню можно открыть только в игре.");
            return true;
        }
        Player player = (Player) sender;

        if (!menuEnabled) {
            player.sendMessage("Установщик выключен в installer.yml.");
            return true;
        }

        if (args.length == 1) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "market":
                case "shop":
                    showList(player, View.MARKET, 0);
                    return true;
                case "installed":
                case "my":
                    showList(player, View.INSTALLED, 0);
                    return true;
                default:
                    break;
            }
        }
        if (args.length != 0) {
            player.sendMessage("Доступно: /libs market или /libs installed.");
            return true;
        }

        Menu menu = new Menu(TITLE);
        menu.frame();
        menu.item(4, card(Material.NETHER_STAR, "&aПлагины OntaDev", List.of()), null);
        menu.item(21, card(Material.CHEST, "&a" + MARKET,
                List.of("&7Бесплатные плагины для этого сервера", "", "&aОткрыть →")), p -> showList(p, View.MARKET, 0));
        menu.item(23, card(Material.BOOK, "&fМои плагины",
                List.of("&7Состояние, зависимости и команды", "", "&aОткрыть →")), p -> showList(p, View.INSTALLED, 0));
        menu.item(47, card(Material.MAP, "&fСайт OntaDev", List.of("&7Открыть ссылку")),
                p -> openWebsite(p, "", 0, "Каталог плагинов"));
        menu.item(49, card(Material.BARRIER, "&7Закрыть", List.of()), Player::closeInventory);
        player.openInventory(menu.inventory);
        return true;
    }

    private void refresh() {
        if (closed || refreshing) {
            return;
        }
        refreshing = true;
        Snapshot previous = snapshot;
        boolean readNotices = notices == null;
        String minecraft = Bukkit.getBukkitVersion().split("-", 2)[0];

        catalogWorker.execute(() -> {
            try {
                var settings = YamlConfiguration.loadConfiguration(data.resolve("installer.yml").toFile());
                int interval = Math.max(30, Math.min(3600, settings.getInt("catalog-refresh-seconds", 120)));
                boolean active = settings.getBoolean("enabled");
                Snapshot fresh = active ? refreshSnapshot(previous, settings, minecraft)
                        : new Snapshot(Map.of(), List.of(), null, false, false);
                Map<String, String> savedNotices = readNotices ? InstallerUpdateNotices.read(data) : null;

                reply(() -> {
                    menuEnabled = active;
                    snapshot = fresh;
                    if (savedNotices != null) {
                        notices = savedNotices;
                    }
                    finishRefresh(interval);
                    if (active) {
                        for (Player player : owner.getServer().getOnlinePlayers()) {
                            notifyUpdates(player);
                        }
                    }
                });
            } catch (RuntimeException e) {
                owner.getLogger().log(Level.WARNING, "Не удалось обновить каталог", e);
                reply(() -> {
                    snapshot = new Snapshot(previous.disk, previous.rows.stream()
                            .map(Row::unavailable).collect(Collectors.toList()), previous.online, true, false);
                    finishRefresh(120);
                });
            }
        });
    }

    private Snapshot refreshSnapshot(Snapshot previous, YamlConfiguration settings, String minecraft) {
        Map<String, PluginDescriptionFile> disk;
        try {
            disk = scanDisk();
        } catch (IOException e) {
            disk = previous.disk;
            owner.getLogger().log(Level.WARNING, "Не удалось прочитать список JAR", e);
        }

        boolean allowNetwork = settings.getBoolean("allow-network");
        Set<String> trusted = trustedHashes(settings);
        String publicKey = catalogPublicKey(settings, trusted);
        Map<String, Row> rows = new LinkedHashMap<>();
        boolean localFailed = false;
        try {
            rows.putAll(readLocalCandidates(allowNetwork, trusted));
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException e) {
            localFailed = true;
            owner.getLogger().log(Level.WARNING, "Не удалось прочитать локальный каталог", e);
        }

        InstallerRemoteCatalog.Catalog online = null;
        boolean networkFailed = false;
        if (allowNetwork && (!trusted.isEmpty() || !publicKey.isBlank())) {
            try {
                online = InstallerRemoteCatalog.fetch(trusted, publicKey);
            } catch (IOException e) {
                networkFailed = true;
                online = previous.online;
                if (!previous.stale) {
                    owner.getLogger().log(Level.WARNING, "Сетевой каталог недоступен. Сохранены последние карточки.", e);
                }
            }
        }
        if (online != null) {
            mergeOnline(rows, online, publicKey, minecraft, networkFailed);
        }
        boolean stale = localFailed || networkFailed;
        return new Snapshot(disk, List.copyOf(rows.values()), online, stale, settings.getBoolean("notify-updates", true));
    }

    private void finishRefresh(int interval) {
        refreshing = false;
        nextRefresh = System.nanoTime() + TimeUnit.SECONDS.toNanos(interval);
        for (Player player : owner.getServer().getOnlinePlayers()) {
            if (authorized(player) && player.getOpenInventory().getTopInventory().getHolder() instanceof Menu) {
                Menu menu = (Menu) player.getOpenInventory().getTopInventory().getHolder();
                if (menu.view != null) {
                    if (menuEnabled) {
                        showList(player, menu.view, menu.page, menu);
                    } else {
                        player.closeInventory();
                    }
                }
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        notifyUpdates(event.getPlayer());
    }

    private void notifyUpdates(Player player) {
        if (notices == null || snapshot.stale || !snapshot.notifyUpdates || !authorized(player)
                || !player.hasPermission(UPDATE_PERMISSION)) {
            return;
        }

        List<String> updates = new ArrayList<>();
        for (Row candidate : snapshot.rows) {
            Plugin installed = owner.getServer().getPluginManager().getPlugin(candidate.name());
            if (installed == null || !installed.getName().equalsIgnoreCase(candidate.name())) {
                continue;
            }

            PluginDescriptionFile info = installed.getDescription();
            Row row = new Row(info, candidate.presentation);
            if (!owned(info) || !row.hasUpdate()) {
                continue;
            }

            String noticeKey = player.getUniqueId() + "." + key(row.name());
            String offered = row.presentation.version;
            String notified = notices.get(noticeKey);
            if (notified != null && !InstallerReleaseVersion.isNewer(notified, offered)) {
                continue;
            }
            notices.put(noticeKey, offered);
            updates.add(row.name() + " " + row.version() + " → " + offered);
        }

        if (!updates.isEmpty()) {
            player.sendMessage("Обновления OntaDev: " + String.join(", ", updates) + ". Подробнее: /libs installed");
            Map<String, String> toSave = Map.copyOf(notices);
            catalogWorker.execute(() -> {
                try {
                    InstallerUpdateNotices.write(data, toSave);
                } catch (IOException e) {
                    owner.getLogger().log(Level.WARNING, "Не удалось сохранить уведомления об обновлениях", e);
                }
            });
        }
    }

    private Map<String, PluginDescriptionFile> scanDisk() throws IOException {
        Map<String, PluginDescriptionFile> result = new LinkedHashMap<>();
        try (var files = Files.list(plugins)) {
            for (Path jar : files.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted().collect(Collectors.toList())) {
                try {
                    PluginDescriptionFile descriptor = InstallerCatalog.describe(jar);
                    result.putIfAbsent(key(descriptor.getName()), descriptor);
                    for (String alias : descriptor.getProvides()) {
                        result.putIfAbsent(key(alias), descriptor);
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return result;
    }

    private Map<String, Row> readLocalCandidates(boolean allowNetwork, Set<String> trusted)
            throws IOException, org.bukkit.configuration.InvalidConfigurationException {
        Map<String, Row> result = new LinkedHashMap<>();
        for (InstallerCatalog.Entry entry : InstallerCatalog.read(data.resolve("installer-catalog.yml"))) {
            if (entry.remote) {
                String denied = !allowNetwork ? "Сетевое скачивание отключено" : !trusted.contains(entry.sha256)
                        ? "SHA-256 не разрешён владельцем сервера" : "";
                result.put(key(entry.name), new Row(entry, null, denied));
                continue;
            }

            try {
                PluginDescriptionFile info = InstallerCatalog.validate(entry, artifacts.resolve(entry.artifact));
                result.put(key(entry.name), new Row(entry, info, ""));
            } catch (Exception e) {
                result.put(key(entry.name), new Row(entry, null, "JAR отсутствует или не прошёл проверку"));
                owner.getLogger().log(Level.WARNING, "Отклонён артефакт " + entry.name, e);
            }
        }
        return result;
    }

    private void mergeOnline(Map<String, Row> rows, InstallerRemoteCatalog.Catalog online,
                             String publicKey, String minecraft, boolean stale) {
        Set<String> approved = online.entries.stream().map(entry -> key(entry.name)).collect(Collectors.toSet());
        for (InstallerCatalog.Entry entry : online.presentation) {
            if (!entry.minecraft.contains(minecraft) || entry.java > Runtime.version().feature()) {
                continue;
            }
            rows.compute(key(entry.name), (name, local) -> {
                if (local != null) {
                    return new Row(local.entry, local.info, local.issue, local.signingKey, local.expires, entry);
                }
                String denied = stale ? "Каталог недоступен. Повтори обновление."
                        : approved.contains(name) ? "" : "SHA-256 не разрешён владельцем сервера";
                return new Row(entry, null, denied, publicKey, online.expires);
            });
        }
    }

    private void showList(Player player, View view, int page) {
        showList(player, view, page, null);
    }

    private void showList(Player player, View view, int page, Menu existing) {
        boolean market = view != View.INSTALLED;
        List<Row> candidates = snapshot.rows;
        Map<String, PluginDescriptionFile> installed = new LinkedHashMap<>(snapshot.disk);
        for (Plugin plugin : owner.getServer().getPluginManager().getPlugins()) {
            installed.put(key(plugin.getName()), plugin.getDescription());
            for (String alias : plugin.getDescription().getProvides()) {
                installed.put(key(alias), plugin.getDescription());
            }
        }

        List<Row> rows = new ArrayList<>();
        if (market) {
            for (Row row : candidates) {
                PluginDescriptionFile current = installed.get(key(row.name()));
                if (current == null) {
                    rows.add(row);
                } else if (view == View.ALL) {
                    rows.add(new Row(current, row.presentation));
                }
            }
        } else {
            failures.forEach(installed::putIfAbsent);
            Map<String, InstallerCatalog.Entry> appearances = new HashMap<>();
            candidates.forEach(row -> appearances.putIfAbsent(key(row.name()), row.presentation));
            installedCards(installed).forEach(info -> rows.add(new Row(info, appearances.get(key(info.getName())))));
            rows.sort(Comparator.comparingInt((Row row) -> failures.containsKey(key(row.name())) ? 0
                    : enabled(row.name()) ? 2 : 1).thenComparing(Row::name));
        }

        Menu menu = existing == null ? new Menu(market ? MARKET : INSTALLED) : existing;
        menu.inventory.clear();
        menu.actions.clear();
        menu.view = view;
        menu.frame();
        int lastPage = Math.max(0, (rows.size() - 1) / PAGE_SIZE);
        int selected = Math.min(page, lastPage);
        menu.page = selected;
        int offset = selected * PAGE_SIZE;
        menu.item(4, card(market ? Material.CHEST : Material.BOOK,
                market ? "&a" + MARKET : "&f" + INSTALLED,
                List.of("&7Плагинов: &f" + rows.size(), "&7Страница &f" + (selected + 1) + "/" + (lastPage + 1))), null);
        for (int i = offset; i < Math.min(offset + PAGE_SIZE, rows.size()); i++) {
            Row row = rows.get(i);
            menu.item(contentSlot(i - offset), icon(row, installed, view, true), p -> showDetails(p, row, installed, view, selected, 0));
        }
        if (rows.isEmpty()) {
            menu.item(22, card(Material.PAPER, refreshing && market ? "&7Каталог загружается…" : "&7Список пока пуст",
                    List.of(view == View.MARKET ? "&7Нет доступных плагинов для установки."
                            : view == View.ALL ? "&7Нет карточек для показа." : "&7Не найдено установленных плагинов.")), null);
        }
        menu.item(46, tab(Material.CHEST, MARKET, market), market ? null : p -> showList(p, View.MARKET, 0));
        if (market) {
            boolean all = view == View.ALL;
            menu.item(48, card(Material.HOPPER, all ? "&aПоказаны все" : "&aТолько неустановленные",
                    List.of(all ? "&7ЛКМ: скрыть установленные" : "&7ЛКМ: показать все плагины каталога")),
                    p -> showList(p, all ? View.MARKET : View.ALL, 0, menu));
        }
        menu.item(49, card(Material.COMPASS, "&fГлавное меню", List.of()), this::open);
        menu.item(REFRESH_SLOT, card(Material.CLOCK, refreshing ? "&eОбновляем каталог…" : "&fОбновить каталог",
                List.of(snapshot.stale ? "&7Последние доступные данные" : "&7ЛКМ: проверить каталог сейчас")),
                p -> {
                    refresh();
                    showList(p, view, selected, menu);
                });
        menu.item(52, tab(Material.BOOK, "Мои плагины", !market), market ? p -> showList(p, View.INSTALLED, 0) : null);
        if (selected > 0) {
            menu.item(45, card(Material.ARROW, "&eПредыдущая страница", List.of()), p -> showList(p, view, selected - 1, menu));
        }
        if (offset + PAGE_SIZE < rows.size()) {
            menu.item(53, card(Material.ARROW, "&eСледующая страница", List.of()), p -> showList(p, view, selected + 1, menu));
        }
        if (existing == null) {
            player.openInventory(menu.inventory);
        }
    }

    static List<PluginDescriptionFile> installedCards(Map<String, PluginDescriptionFile> installed) {
        return installed.values().stream().distinct().filter(PluginInstaller::owned).collect(Collectors.toList());
    }

    private static boolean owned(PluginDescriptionFile info) {
        String name = key(info.getName());
        String main = info.getMain();
        return (name.startsWith("ontadev_") && main.startsWith("com.ontadev."))
                || (name.startsWith("ppfss_") && main.startsWith("com.ppfss."));
    }

    private ItemStack icon(Row row, Map<String, PluginDescriptionFile> installed, View view, boolean showAction) {
        String state = status(row, installed);
        var style = InstallerCardText.style(row.name(), Material.BOOK);
        List<String> lore = new ArrayList<>();
        Material material = style.icon;
        String display = row.title(state);
        String texture = style.texture;
        boolean customStatus = false;
        if (row.presentation != null) {
            var entry = row.presentation;
            var placeholders = Placeholders.of("plugin_name", row.name())
                    .add("version", row.version()).add("status", state);
            lore.addAll(placeholders.apply(entry.lore));
            if (row.entry == null) {
                lore.removeIf(PluginInstaller::isVersionLine);
            }
            customStatus = entry.lore.stream().anyMatch(line -> line.contains("<status>"));
            if (!entry.material.equalsIgnoreCase("AUTO")) {
                Material configured = Material.matchMaterial(entry.material);
                if (configured != null && configured.isItem() && !configured.isAir()) {
                    material = configured;
                    texture = entry.texture;
                }
            }
        }

        if (lore.size() > 5) {
            lore.subList(5, lore.size()).clear();
            customStatus = lore.contains(state);
        }
        if (lore.stream().noneMatch(line -> !line.isBlank() && !isVersionLine(line) && !line.equals(state))) {
            List<String> description = style.description;
            if (description.isEmpty() && row.info != null && row.info.getDescription() != null
                    && !row.info.getDescription().isBlank()) {
                description = List.of(row.info.getDescription());
            }
            lore.addAll(0, description.stream().map(line -> InstallerCardText.DESCRIPTION + line)
                    .collect(Collectors.toList()));
        }
        if (!lore.isEmpty()) {
            lore.add(InstallerCardText.DIVIDER);
        }
        if (lore.stream().noneMatch(PluginInstaller::isVersionLine)) {
            lore.add(InstallerCardText.LABEL + "Версия: " + InstallerCardText.VALUE + row.version());
        }
        if (!customStatus) {
            lore.add(state);
        }
        if (row.hasUpdate()) {
            lore.add(InstallerCardText.VALUE + (snapshot.stale ? "Последняя известная версия: " : "Доступно обновление: ")
                    + row.version() + " → " + row.presentation.version);
        }
        if (view == View.ALL && row.entry == null) {
            lore.add(InstallerCardText.LABEL + "Уже установлен");
        }
        List<String> dependencies = dependencies(row, installed);
        if (!dependencies.isEmpty()) {
            lore.add("<reset> ");
            lore.add(InstallerCardText.LABEL + "Зависимости");
            dependencies.stream().limit(8).forEach(lore::add);
            if (dependencies.size() > 8) {
                lore.add(InstallerCardText.LABEL + "Ещё в карточке плагина");
            }
        }
        if (showAction) {
            lore.add("<reset> ");
            lore.add(InstallerCardText.TITLE + "ЛКМ: подробнее");
        }
        ItemStack item = card(material, display, lore);
        if (material == Material.PLAYER_HEAD && !texture.isBlank() && texture.length() <= 4096) {
            try {
                Base64.getDecoder().decode(texture);
                ItemStack head = new PlayerHeadModel().texture(texture).toItemStack();
                ItemMeta meta = head.getItemMeta();
                meta.displayName(item.getItemMeta().displayName());
                meta.lore(item.getItemMeta().lore());
                head.setItemMeta(meta);
                return head;
            } catch (RuntimeException ignored) {
            }
        }
        return item;
    }

    private static boolean isVersionLine(String line) {
        return !line.isBlank() && new Message(line).getFirstStringParsed().startsWith("Версия:");
    }

    private void showDetails(Player player, Row row, Map<String, PluginDescriptionFile> installed, View view, int listPage, int page) {
        String title = new Message(row.title(status(row, installed))).getFirstStringParsed();
        Menu menu = new Menu(title);
        menu.frame();
        menu.item(4, icon(row, installed, view, false), null);
        List<ItemStack> details = new ArrayList<>();
        for (String dependency : dependencies(row, installed)) {
            details.add(card(Material.IRON_NUGGET, dependency, List.of("&7Зависимость")));
        }
        if (row.info != null) {
            if (row.info.getDescription() != null && !row.info.getDescription().isBlank()) {
                details.add(card(Material.PAPER, "&fОписание", List.of(row.info.getDescription())));
            }
            if (row.info.getCommands() != null) {
                row.info.getCommands().forEach((name, properties) -> {
                    List<String> lore = new ArrayList<>();
                    if (properties != null) {
                        append(lore, properties.get("description"), "&7");
                        append(lore, properties.get("usage"), "&f");
                        append(lore, properties.get("permission"), "&7Право: &f");
                        append(lore, properties.get("aliases"), "&7Алиасы: &f");
                    }
                    details.add(card(Material.WRITABLE_BOOK, "&f/" + name, lore));
                });
            }
            if (row.info.getWebsite() != null && !row.info.getWebsite().isBlank()) {
                details.add(card(Material.MAP, "&fСайт", List.of(row.info.getWebsite())));
            }
        }
        int start = page * PAGE_SIZE;
        for (int i = start; i < Math.min(start + PAGE_SIZE, details.size()); i++) {
            menu.item(contentSlot(i - start), details.get(i), null);
        }
        if (page > 0) {
            menu.item(45, card(Material.ARROW, "&eПредыдущая страница", List.of()), p -> showDetails(p, row, installed, view, listPage, page - 1));
        }
        if (start + PAGE_SIZE < details.size()) {
            menu.item(53, card(Material.ARROW, "&eСледующая страница", List.of()), p -> showDetails(p, row, installed, view, listPage, page + 1));
        }
        menu.item(47, card(Material.MAP, "&fОткрыть на сайте", List.of("&7Страница плагина или каталог OntaDev")),
                p -> openWebsite(p, row.name(), row.presentation == null ? 0 : row.presentation.productId,
                        title));
        menu.item(49, card(Material.ARROW, "&fНазад к списку", List.of()), p -> showList(p, view, listPage));
        if (row.entry != null) {
            String blocker = blocker(row, installed);
            menu.item(51, card(blocker.isEmpty() ? Material.LIME_DYE : Material.BARRIER,
                            blocker.isEmpty() ? "&aУстановить и включить" : "&cУстановка недоступна", List.of(blocker)),
                    blocker.isEmpty() ? p -> install(p, row) : null);
        }
        player.openInventory(menu.inventory);
    }

    private void openWebsite(Player player, String pluginName, long productId, String title) {
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.setTitle("OntaDev");
        meta.setAuthor("OntaDev");
        meta.addPages(InstallerWebsite.page(pluginName, productId, Component.text(title)));
        book.setItemMeta(meta);

        player.closeInventory();
        player.openBook(book);
    }

    private static void append(List<String> lines, Object value, String prefix) {
        if (value != null && !value.toString().isBlank()) {
            lines.add(prefix + value);
        }
    }

    private static int contentSlot(int index) {
        return 10 + (index / 7) * 9 + index % 7;
    }

    private static ItemStack tab(Material icon, String name, boolean selected) {
        return card(icon, (selected ? "&a" : "&f") + name,
                List.of(selected ? "&7Текущий раздел" : "&aОткрыть →"));
    }

    private String status(Row row, Map<String, PluginDescriptionFile> installed) {
        if (row.entry != null) {
            String blocker = blocker(row, installed);
            return blocker.isEmpty() ? InstallerCardText.OK + "Можно установить" : InstallerCardText.ERROR + blocker;
        }
        if (enabled(row.name())) {
            return InstallerCardText.OK + "Включён";
        }
        if (failures.containsKey(key(row.name()))) {
            return InstallerCardText.ERROR + "Ошибка загрузки. См. консоль";
        }
        for (String dependency : row.required()) {
            if (!enabled(dependency)) {
                return InstallerCardText.ERROR + dependencyBlock(dependency, installed);
            }
        }
        return installed.containsKey(key(row.name())) && loaded(row.name())
                ? InstallerCardText.WARN + "Выключен" : InstallerCardText.ERROR + "Не загружен. Причина неизвестна";
    }

    private List<String> dependencies(Row row, Map<String, PluginDescriptionFile> installed) {
        List<String> lines = new ArrayList<>();
        for (String name : row.required()) {
            lines.add(dependencyStatus(name, installed));
        }
        for (String name : row.optional()) {
            lines.add(dependencyStatus(name, installed) + InstallerCardText.LABEL + " (по желанию)");
        }
        return lines;
    }

    private String dependencyStatus(String name, Map<String, PluginDescriptionFile> installed) {
        return InstallerCardText.LABEL + name + ": " + (enabled(name) ? InstallerCardText.OK + "включён"
                : installed.containsKey(key(name)) ? InstallerCardText.WARN + "выключен"
                : InstallerCardText.ERROR + "нет");
    }

    private String blocker(Row row) {
        return blocker(row, null);
    }

    private String dependencyBlock(String dependency, Map<String, PluginDescriptionFile> installed) {
        if (installed == null) {
            return "Требуется активный плагин: " + dependency;
        }
        return (installed.containsKey(key(dependency)) ? "Нужно включить " : "Нужно установить ") + dependency;
    }

    private String blocker(Row row, Map<String, PluginDescriptionFile> installed) {
        if (!row.issue.isEmpty()) {
            return row.issue;
        }
        if (loaded(row.name()) || failures.containsKey(key(row.name()))) {
            return "Плагин уже зарегистрирован или требуется перезапуск после ошибки";
        }
        var entry = row.entry;
        String minecraft = Bukkit.getBukkitVersion().split("-", 2)[0];
        if (!entry.minecraft.contains(minecraft) || Runtime.version().feature() < entry.java) {
            return "Версия Minecraft или Java не поддерживается";
        }
        for (String dependency : row.required()) {
            if (!enabled(dependency)) {
                return dependencyBlock(dependency, installed);
            }
        }
        return "";
    }

    private void install(Player player, Row row) {
        if (busy || !authorized(player)) {
            return;
        }
        if (!installationAllowed(row)) {
            player.sendMessage("Установка отключена в installer.yml.");
            return;
        }
        String blocker = blocker(row);
        if (!blocker.isEmpty()) {
            player.sendMessage(blocker);
            return;
        }

        busy = true;
        Inventory original = player.getOpenInventory().getTopInventory();
        player.sendMessage("Проверяю JAR перед установкой…");
        worker.execute(() -> {
            Path staged = null;
            try {
                if (scanDisk().containsKey(key(row.name()))) {
                    throw new IOException("Плагин уже установлен на диске");
                }
                staged = Files.createTempFile(plugins, ".ontadev-install-", ".part");
                InstallerArtifacts.fetch(row.entry, artifacts, staged);
                var actual = InstallerCatalog.validate(row.entry, staged);
                Path verified = staged;
                pending.set(verified);
                if (!reply(() -> activate(player, original, new Row(row.entry, actual, "", row.signingKey, row.expires), verified))) {
                    pending.compareAndSet(staged, null);
                    Files.deleteIfExists(staged);
                }
            } catch (Exception e) {
                if (staged != null) {
                    pending.compareAndSet(staged, null);
                    remove(staged);
                }
                reply(() -> {
                    busy = false;
                    owner.getLogger().log(Level.WARNING, "Установка отклонена: " + row.name(), e);
                    if (authorized(player)) {
                        player.sendMessage("Установка отклонена. Подробности в консоли.");
                    }
                });
            }
        });
    }

    private void stageUpdate(CommandSender sender, String pluginName) {
        if (closed || busy) {
            sender.sendMessage("Установщик занят. Повтори команду позже.");
            return;
        }

        Plugin plugin = java.util.Arrays.stream(owner.getServer().getPluginManager().getPlugins())
                .filter(installed -> installed.getName().equalsIgnoreCase(pluginName))
                .findFirst().orElse(null);
        if (plugin == null || !owned(plugin.getDescription())) {
            sender.sendMessage("Установленный плагин OntaDev с таким именем не найден.");
            return;
        }

        PluginDescriptionFile running = plugin.getDescription();
        YamlConfiguration settings = YamlConfiguration.loadConfiguration(data.resolve("installer.yml").toFile());
        String signingKey = catalogPublicKey(settings, trustedHashes(settings));
        if (!settings.getBoolean("enabled") || !settings.getBoolean("allow-network") || signingKey.isBlank()) {
            sender.sendMessage("Для обновления включи установщик и доступ к подписанному каталогу в installer.yml.");
            return;
        }

        Path updateFolder = owner.getServer().getUpdateFolderFile().toPath();
        String minecraft = Bukkit.getBukkitVersion().split("-", 2)[0];
        busy = true;
        sender.sendMessage("Проверяю обновление " + running.getName() + "…");
        worker.execute(() -> prepareStagedUpdate(sender, plugin, running, signingKey, minecraft, updateFolder));
    }

    private void prepareStagedUpdate(CommandSender sender, Plugin plugin, PluginDescriptionFile running,
                                     String signingKey, String minecraft, Path updateFolder) {
        Path staged = null;
        try {
            var catalog = InstallerRemoteCatalog.fetch(Set.of(), signingKey);
            var entry = catalog.entries.stream().filter(release -> release.name.equals(running.getName()))
                    .findFirst().orElseThrow(() -> new IOException("Плагин не найден в подписанном каталоге."));
            if (catalog.expires <= java.time.Instant.now().getEpochSecond()) {
                throw new IOException("Подпись каталога устарела. Повтори попытку.");
            }
            if (!InstallerReleaseVersion.isNewer(running.getVersion(), entry.version)) {
                finishStagedUpdate(sender, "Более новой версии нет. Сейчас установлена " + running.getVersion() + ".");
                return;
            }
            if (!entry.minecraft.contains(minecraft) || Runtime.version().feature() < entry.java) {
                throw new IOException("Обновление не поддерживает текущую версию Minecraft или Java.");
            }

            var installed = InstallerStagedUpdate.locate(plugins, running);
            Path folder = InstallerStagedUpdate.folder(plugins, updateFolder);
            Path target = folder.resolve(installed.jar.getFileName());
            if (InstallerStagedUpdate.alreadyStaged(target, entry)) {
                finishStagedUpdate(sender, "Версия " + entry.version + " уже ждёт перезапуска сервера.");
                return;
            }

            staged = Files.createTempFile(folder, ".ontadev-update-", ".part");
            InstallerArtifacts.fetch(entry, artifacts, staged);
            var candidate = InstallerCatalog.validateStagedUpdate(entry, staged);
            if (!owned(candidate) || !candidate.getMain().equals(running.getMain())) {
                throw new IOException("Точка входа нового JAR отличается от установленного плагина.");
            }

            Path verified = staged;
            pending.set(verified);
            if (reply(() -> publishStagedUpdate(sender, plugin, entry, catalog.expires, signingKey,
                    installed, target, verified))) {
                staged = null;
            }
        } catch (Exception e) {
            owner.getLogger().log(Level.WARNING, "Обновление отклонено: " + running.getName(), e);
            finishStagedUpdate(sender, "Обновление не подготовлено. Причина в консоли сервера.");
        } finally {
            if (staged != null) {
                pending.compareAndSet(staged, null);
                remove(staged);
            }
        }
    }

    private void publishStagedUpdate(CommandSender sender, Plugin plugin, InstallerCatalog.Entry entry, long expires,
                                     String signingKey, InstallerStagedUpdate.Installed installed,
                                     Path target, Path staged) {
        try {
            if (!mayPublishStagedUpdate(sender)) {
                return;
            }

            var settings = YamlConfiguration.loadConfiguration(data.resolve("installer.yml").toFile());
            if (!settings.getBoolean("enabled") || !settings.getBoolean("allow-network")
                    || !signingKey.equals(catalogPublicKey(settings, trustedHashes(settings)))
                    || expires <= java.time.Instant.now().getEpochSecond()) {
                throw new IOException("Настройки изменились или подпись каталога устарела.");
            }
            if (owner.getServer().getPluginManager().getPlugin(plugin.getName()) != plugin
                    || !target.getParent().equals(owner.getServer().getUpdateFolderFile().toPath().toAbsolutePath().normalize())) {
                throw new IOException("Запущенный плагин или папка обновлений изменились.");
            }
            for (String dependency : entry.required) {
                if (!enabled(dependency)) {
                    throw new IOException("Для обновления требуется включить зависимость: " + dependency + ".");
                }
            }

            InstallerStagedUpdate.publish(target, staged, installed);
            sender.sendMessage("Подготовлено обновление " + entry.name + " до " + entry.version
                    + ". Текущая версия работает до перезапуска сервера.");
        } catch (IOException | RuntimeException e) {
            owner.getLogger().log(Level.WARNING, "Не удалось подготовить обновление: " + entry.name, e);
            sender.sendMessage("Обновление не подготовлено. Причина в консоли сервера.");
        } finally {
            pending.compareAndSet(staged, null);
            remove(staged);
            busy = false;
        }
    }

    private void finishStagedUpdate(CommandSender sender, String message) {
        reply(() -> {
            busy = false;
            if (mayPublishStagedUpdate(sender)) {
                sender.sendMessage(message);
            }
        });
    }

    private boolean mayPublishStagedUpdate(CommandSender sender) {
        return !closed && sender.hasPermission(PERMISSION) && sender.hasPermission(STAGE_UPDATE_PERMISSION)
                && (!(sender instanceof Player) || ((Player) sender).isOnline());
    }

    private void activate(Player player, Inventory original, Row row, Path staged) {
        Path target = plugins.resolve(row.name() + ".jar");
        boolean published = false;
        boolean active = false;
        try {
            if (!viewing(player, original) || !installationAllowed(row)) {
                return;
            }
            String blocker = blocker(row);
            if (!blocker.isEmpty()) {
                player.sendMessage(blocker);
                return;
            }

            Files.createLink(target, staged);
            published = true;
            Plugin plugin = owner.getServer().getPluginManager().loadPlugin(target.toFile());
            if (plugin == null) {
                throw new IllegalStateException("Сервер не загрузил JAR");
            }
            plugin.onLoad();
            owner.getServer().getPluginManager().enablePlugin(plugin);
            if (!plugin.isEnabled()) {
                throw new IllegalStateException("Плагин не включился");
            }
            active = true;
            boolean commandsSynced = syncLegacyCommands();
            if (!owner.getServer().getBukkitVersion().startsWith("1.16.")) {
                commandsSynced = HotLoadCommands.refresh(owner.getServer().getOnlinePlayers(), owner.getLogger());
            }
            player.sendMessage("Плагин " + row.name() + " включён без перезапуска.");
            if (!commandsSynced) {
                player.sendMessage("Не удалось обновить список команд для всех игроков. Подробности в консоли.");
            }
            open(player);
        } catch (Exception | LinkageError e) {
            if (published) {
                failures.put(key(row.name()), row.info);
            }
            owner.getLogger().log(Level.WARNING, "Не удалось включить " + row.name(), e);
            if (authorized(player)) {
                player.sendMessage("Плагин не включился. Подробности в консоли.");
            }
        } finally {
            if (published && !active) {
                remove(target);
            }
            pending.compareAndSet(staged, null);
            remove(staged);
            busy = false;
        }
    }

    private boolean syncLegacyCommands() {
        var server = owner.getServer();
        if (!server.getBukkitVersion().startsWith("1.16.")) {
            return true;
        }

        // Paper 1.16 only rebuilds the command dispatcher during the usual startup.
        try {
            server.getClass().getMethod("syncCommands").invoke(server);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            owner.getLogger().log(Level.WARNING, "Не удалось обновить дерево команд Paper 1.16", e);
            return false;
        }
    }

    private void remove(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            owner.getLogger().log(Level.SEVERE, "Не удалось убрать файл установщика: " + path.getFileName(), e);
        }
    }

    private boolean setting(String name) {
        return YamlConfiguration.loadConfiguration(data.resolve("installer.yml").toFile()).getBoolean(name);
    }

    private static Set<String> trustedHashes(YamlConfiguration settings) {
        return settings.getStringList("trusted-sha256").stream().filter(InstallerCatalog::validHash)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static String catalogPublicKey(YamlConfiguration settings, Set<String> trusted) {
        return InstallerCatalogSignature.effectiveKey(settings.getString("catalog-public-key", ""), !trusted.isEmpty());
    }

    private boolean installationAllowed(Row row) {
        YamlConfiguration settings = YamlConfiguration.loadConfiguration(data.resolve("installer.yml").toFile());
        if (!settings.getBoolean("enabled") || snapshot.rows.stream().noneMatch(current -> current.issue.isEmpty()
                && current.name().equalsIgnoreCase(row.name()) && current.entry.remote == row.entry.remote
                && current.entry.sha256.equals(row.entry.sha256) && current.entry.artifact.equals(row.entry.artifact))) {
            return false;
        }
        if (!row.entry.remote) return true;
        if (!settings.getBoolean("allow-network")) return false;

        Set<String> trusted = trustedHashes(settings);
        String publicKey = catalogPublicKey(settings, trusted);
        if (row.expires > 0) {
            return row.expires > java.time.Instant.now().getEpochSecond() && row.signingKey.equals(publicKey);
        }
        // Manual local remote rows can still explicitly pin a digest. A bare response
        // obtained before enabling key mode must not retain permission to install.
        return (row.signingKey == null || publicKey.isBlank()) && trusted.contains(row.entry.sha256);
    }

    private boolean enabled(String name) {
        Plugin plugin = find(name);
        return plugin != null && plugin.isEnabled();
    }

    private boolean loaded(String name) {
        return find(name) != null;
    }

    private Plugin find(String name) {
        for (Plugin plugin : owner.getServer().getPluginManager().getPlugins()) {
            if (plugin.getName().equalsIgnoreCase(name)
                    || plugin.getDescription().getProvides().stream().anyMatch(name::equalsIgnoreCase)) {
                return plugin;
            }
        }
        return null;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private boolean reply(Runnable callback) {
        if (closed) {
            return false;
        }
        try {
            owner.getServer().getScheduler().runTask(owner, callback);
            return true;
        } catch (IllegalStateException | IllegalArgumentException e) {
            if (!closed && owner.isEnabled()) {
                throw e;
            }
            return false;
        }
    }

    private boolean authorized(Player player) {
        return !closed && player.isOnline() && player.hasPermission(PERMISSION);
    }

    private boolean viewing(Player player, Inventory from) {
        return authorized(player) && player.getOpenInventory().getTopInventory() == from;
    }

    private static ItemStack card(Material material, String display, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(render(display, 160));
        meta.lore(lore.stream().filter(line -> !line.isBlank()).limit(24)
                .map(line -> render(line, 240)).collect(Collectors.toList()));
        item.setItemMeta(meta);
        return item;
    }

    private static Component render(String text, int limit) {
        String bounded = text.replace('\n', ' ').replace('\r', ' ');
        if (bounded.length() > limit) {
            bounded = bounded.substring(0, limit);
        }
        if (bounded.isBlank()) {
            return Component.text(" ");
        }
        return new Message(bounded).getFirstComponentParsed().decoration(TextDecoration.ITALIC, false);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Menu)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player) || !event.getClick().isLeftClick()
                || event.isShiftClick() || event.getRawSlot() < 0 || event.getRawSlot() >= 54) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        if (!authorized(player)) {
            return;
        }
        Inventory original = event.getView().getTopInventory();
        Consumer<Player> action = ((Menu) original.getHolder()).actions.get(event.getRawSlot());
        if (action != null) {
            reply(() -> {
                if (viewing(player, original) && ((Menu) original.getHolder()).actions.get(event.getRawSlot()) == action) {
                    action.accept(player);
                }
            });
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Menu) {
            event.setCancelled(true);
        }
    }

    @Override
    public void close() {
        closed = true;
        if (refreshTimer != null) {
            refreshTimer.cancel();
        }
        catalogWorker.shutdown();
        worker.shutdownNow();
        Path staged = pending.getAndSet(null);
        if (staged != null) {
            remove(staged);
        }
        HandlerList.unregisterAll(this);
        for (Player player : owner.getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Menu) {
                player.closeInventory();
            }
        }
    }

    private static final class Menu implements InventoryHolder {
        final Inventory inventory;
        final Map<Integer, Consumer<Player>> actions = new HashMap<>();
        View view;
        int page;

        private Menu(String title) {
            inventory = Bukkit.createInventory(this, 54, title);
        }

        void frame() {
            ItemStack border = card(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int slot = 0; slot < 54; slot++) {
                int column = slot % 9;
                if (slot < 9 || slot >= 45 || column == 0 || column == 8) {
                    inventory.setItem(slot, border);
                }
            }
        }

        void item(int slot, ItemStack item, Consumer<Player> action) {
            inventory.setItem(slot, item);
            if (action != null) {
                actions.put(slot, action);
            }
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class Snapshot {
        final Map<String, PluginDescriptionFile> disk;
        final List<Row> rows;
        final InstallerRemoteCatalog.Catalog online;
        final boolean stale;
        final boolean notifyUpdates;

        Snapshot(Map<String, PluginDescriptionFile> disk, List<Row> rows, InstallerRemoteCatalog.Catalog online,
                 boolean stale, boolean notifyUpdates) {
            this.disk = Map.copyOf(disk);
            this.rows = List.copyOf(rows);
            this.online = online;
            this.stale = stale;
            this.notifyUpdates = notifyUpdates;
        }
    }

    private static final class Row {
        final InstallerCatalog.Entry entry;
        final PluginDescriptionFile info;
        final InstallerCatalog.Entry presentation;
        final String issue;
        final String signingKey;
        final long expires;

        Row(InstallerCatalog.Entry entry, PluginDescriptionFile info, String issue) {
            this(entry, info, issue, null, 0);
        }

        Row(PluginDescriptionFile info, InstallerCatalog.Entry presentation) {
            this(null, info, "", null, 0, presentation);
        }

        Row(InstallerCatalog.Entry entry, PluginDescriptionFile info, String issue, String signingKey, long expires) {
            this(entry, info, issue, signingKey, expires, entry);
        }

        private Row(InstallerCatalog.Entry entry, PluginDescriptionFile info, String issue, String signingKey,
                    long expires, InstallerCatalog.Entry presentation) {
            this.entry = entry;
            this.info = info;
            this.presentation = presentation;
            this.issue = issue;
            this.signingKey = signingKey;
            this.expires = expires;
        }

        Row unavailable() {
            return new Row(entry, info, "Каталог недоступен. Повтори обновление.", signingKey, expires, presentation);
        }

        boolean hasUpdate() {
            return entry == null && presentation != null && name().equalsIgnoreCase(presentation.name)
                    && InstallerReleaseVersion.isNewer(version(), presentation.version);
        }

        List<String> required() {
            return info == null ? entry.required : info.getDepend();
        }

        List<String> optional() {
            return info == null ? entry.optional : info.getSoftDepend();
        }

        String name() {
            return entry == null ? info.getName() : entry.name;
        }

        String version() {
            return entry == null ? info.getVersion() : entry.version;
        }

        String title(String status) {
            if (presentation == null) {
                return InstallerCardText.TITLE + name();
            }

            String fallback = InstallerCardText.style(name(), Material.BOOK).title;
            String template = presentation.displayName;
            if (template.isBlank() || template.equals("&a<plugin_name>") || template.equals("<plugin_name>")) {
                return fallback;
            }

            return Placeholders.of("plugin_name", name()).add("version", version()).add("status", status)
                    .apply(template).stream().findFirst().filter(line -> !line.isBlank()).orElse(fallback);
        }
    }
}
