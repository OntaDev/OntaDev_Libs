// OntaDev_Libs Plugin
// Авторские права (c) 2026 OntaDev
// Лицензия: MIT

package com.ontadev.libs.menu;

import com.ontadev.libs.ioc.annotation.AutoListener;
import com.ontadev.libs.item.ItemModel;
import com.ontadev.libs.menu.manager.MenuManager;
import com.ontadev.libs.menu.task.MenuTask;
import com.ontadev.libs.menu.task.MenuTaskState;
import com.ontadev.libs.player.PlayerResolver;
import com.ontadev.libs.player.PlayerSnapshot;
import com.ontadev.libs.util.MainThreadExecutor;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@AutoListener
public class MenuManagerImpl implements MenuManager, Listener {
    @Getter
    private long currentTick = 0L;

    private final PriorityQueue<MenuTaskState> queue = new PriorityQueue<>(Comparator.comparingLong(MenuTaskState::getNextRun));

    private final MainThreadExecutor mainThread;
    private final PlayerResolver playerResolver;

    private final Map<String, AbstractMenu> menus = new ConcurrentHashMap<>();

    private final Map<UUID, MenuSession> activeSessions = new ConcurrentHashMap<>();

    private final Map<UUID, Long> openTickets = new ConcurrentHashMap<>();

    public MenuManagerImpl(Plugin plugin, PlayerResolver playerResolver) {
        this.mainThread = new MainThreadExecutor(plugin);
        this.playerResolver = playerResolver;

        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    @Override
    public <T extends AbstractMenu> void registerMenu(T menu) {
        String id = menu.id();
        menus.compute(id, (key, previous) -> {
            if (previous != null && isMenuOwnerEnabled(previous)) {
                throw new IllegalStateException("Меню с id '" + id + "' уже зарегистрировано");
            }

            return menu;
        });

        menu.setMenuManager(this);

        runSyncAsync(() -> {
            if (isMenuOwnerEnabled(menu)) {
                menu.resolvedStaticItemStacks();
            }
        })
                .exceptionally(ex -> {
                    log.error("Не удалось предварительно построить статичные предметы меню '{}'", id, ex);
                    return null;
                });
    }

    public void releaseMenus(ClassLoader ownerLoader) {
        menus.values().removeIf(menu -> menu.getClass().getClassLoader() == ownerLoader);
        queue.removeIf(state -> state.getSession().getAbstractMenu().getClass().getClassLoader() == ownerLoader);

        activeSessions.forEach((uuid, session) -> {
            if (session.getAbstractMenu().getClass().getClassLoader() != ownerLoader
                    || !activeSessions.remove(uuid, session)) {
                return;
            }

            session.setClosed(true);

            Player player = session.getPlayer();
            if (player.isOnline() && player.getOpenInventory().getTopInventory() == session.getInventory()) {
                player.closeInventory();
            }
        });
    }

    private boolean isMenuOwnerEnabled(AbstractMenu menu) {
        try {
            return JavaPlugin.getProvidingPlugin(menu.getClass()).isEnabled();
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            return true;
        }
    }

    @Override
    public AbstractMenu getMenu(String id) {
        return menus.get(id);
    }

    @Override
    public CompletableFuture<Void> open(AbstractMenu abstractMenu, PlayerSnapshot snapshot) {
        try {
            return playerResolver.getPlayer(snapshot)
                    .thenCompose(player -> {
                        if (player == null || !player.isOnline()) {
                            return CompletableFuture.completedFuture(null);
                        }

                        UUID uuid = player.getUniqueId();
                        long ticket = openTickets.merge(uuid, 1L, Long::sum);

                        return runSyncAsync(() -> {
                            if (!player.isOnline()) return;
                            if (!Objects.equals(openTickets.get(uuid), ticket)) return;
                            if (!isMenuOwnerEnabled(abstractMenu)) return;

                            openInternalSync(abstractMenu, player, snapshot);
                        });
                    })
                    .exceptionally(ex -> {
                        log.warn("Не удалось открыть меню '{}' для {}", abstractMenu.id(), snapshot, ex);
                        return null;
                    });
        } catch (Exception ex) {
            log.warn("Не удалось открыть меню '{}' для {}", abstractMenu.id(), snapshot, ex);
            return CompletableFuture.failedFuture(ex);
        }
    }

    @Override
    public CompletableFuture<Void> open(String menuId, PlayerSnapshot snapshot) {
        AbstractMenu abstractMenu = menus.get(menuId);
        if (abstractMenu == null) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("Нет зарегистрированного меню с id '" + menuId + "'"));
        }
        return open(abstractMenu, snapshot);
    }

    @Override
    public CompletableFuture<Void> open(AbstractMenu abstractMenu, Player player) {
        return open(abstractMenu, playerResolver.getPlayerSnapshot(player));
    }

    @Override
    public CompletableFuture<Void> close(PlayerSnapshot snapshot) {
        try {
            return playerResolver.getPlayer(snapshot)
                    .thenCompose(player -> {
                        if (player == null || !player.isOnline()) {
                            return CompletableFuture.completedFuture(null);
                        }
                        return runSyncAsync(player::closeInventory);
                    })
                    .exceptionally(ex -> {
                        log.warn("Не удалось закрыть меню для {}", snapshot, ex);
                        return null;
                    });
        } catch (Exception ex) {
            log.warn("Не удалось закрыть меню для {}", snapshot, ex);
            return CompletableFuture.failedFuture(ex);
        }
    }

    @Override
    public CompletableFuture<Optional<AbstractMenu>> activeMenu(PlayerSnapshot snapshot) {
        return uuidOf(snapshot)
                .thenApply(uuidOpt -> uuidOpt
                        .map(activeSessions::get)
                        .map(MenuSession::getAbstractMenu));
    }

    @Override
    public CompletableFuture<Void> refresh(PlayerSnapshot snapshot) {
        return uuidOf(snapshot)
                .thenCompose(uuidOpt -> {
                    if (uuidOpt.isEmpty()) {
                        return CompletableFuture.completedFuture(null);
                    }

                    UUID uuid = uuidOpt.get();
                    return runSyncAsync(() -> {
                        MenuSession session = activeSessions.get(uuid);
                        if (session != null) {
                            renderSession(session);
                        }
                    });
                })
                .exceptionally(ex -> {
                    log.warn("Не удалось обновить меню для {}", snapshot, ex);
                    return null;
                });
    }

    private void openInternalSync(AbstractMenu abstractMenu, Player player, PlayerSnapshot snapshot) {
        var titleComponent = abstractMenu.title(snapshot).getComponents().get(0);
        Inventory inventory;

        if (abstractMenu.inventoryType() == null){
            inventory = Bukkit.createInventory(null, abstractMenu.size(), titleComponent);
        }else {
            inventory = Bukkit.createInventory(null, abstractMenu.inventoryType(), titleComponent);
        }

        abstractMenu.onOpen(snapshot, player, inventory);

        MenuSession session = new MenuSession(abstractMenu, inventory, abstractMenu.resolveItems(snapshot), snapshot, player);
        renderSession(session);

        activeSessions.put(player.getUniqueId(), session);

        abstractMenu.tasks().forEach(task -> queue.offer(new MenuTaskState(task, session, currentTick)));

        if (abstractMenu.refreshPeriod() > 0) {
            MenuTask task = MenuTask.every(abstractMenu.refreshPeriod(), s -> renderSession(session));
            queue.offer(new MenuTaskState(task, session, currentTick));
        }

        player.openInventory(inventory);
    }

    private void renderSession(MenuSession session) {
        AbstractMenu abstractMenu = session.getAbstractMenu();
        Inventory inventory = session.getInventory();
        PlayerSnapshot snapshot = session.getPlayerSnapshot();

        Map<Integer, ItemModel> items = abstractMenu.resolveItems(snapshot);
        Map<Integer, ItemStack> staticStacks = abstractMenu.resolvedStaticItemStacks();

        items.forEach((slot, model) -> {
            if (slot < 0 || slot >= inventory.getSize()) return;

            ItemStack stack = staticStacks.containsKey(slot)
                    ? staticStacks.get(slot).clone()
                    : model.toItemStack();

            inventory.setItem(slot, stack);
        });

        session.setItems(items);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        MenuSession session = activeSessions.get(event.getWhoClicked().getUniqueId());
        boolean sameInventory = session != null && event.getView().getTopInventory() == session.getInventory();

        if (session == null || !sameInventory) {
            return;
        }

        if (!isMenuOwnerEnabled(session.getAbstractMenu())) {
            event.setCancelled(true);
            return;
        }

        if (session.getAbstractMenu().onClick(session.getPlayerSnapshot(), event)) {
            return;
        }

        int rawSlot = event.getRawSlot();
        ItemModel model = (rawSlot >= 0 && rawSlot < session.getInventory().getSize())
                ? session.itemAt(rawSlot)
                : null;

        if (model != null) {
            model.handleClick(event);
        } else if (!session.getAbstractMenu().isEditable()) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        MenuSession session = activeSessions.get(event.getWhoClicked().getUniqueId());
        if (session == null || event.getView().getTopInventory() != session.getInventory()) {
            return;
        }

        if (!isMenuOwnerEnabled(session.getAbstractMenu())) {
            event.setCancelled(true);
            return;
        }

        if (session.getAbstractMenu().onDrag(session.getPlayerSnapshot(), event)) {
            return;
        }

        int topSize = session.getInventory().getSize();
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot >= topSize) continue;

            ItemModel model = session.itemAt(rawSlot);
            if (model != null) {
                model.handleDrag(event);
                return;
            }

            if (!session.getAbstractMenu().isEditable()) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        MenuSession session = activeSessions.get(event.getPlayer().getUniqueId());
        if (session == null) return;

        if (!isMenuOwnerEnabled(session.getAbstractMenu())) {
            event.setCancelled(true);
            return;
        }

        if (session.getAbstractMenu().onDrop(session.getPlayerSnapshot(), event)) {
            return;
        }

        if (!session.getAbstractMenu().isEditable()) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        MenuSession session = activeSessions.get(uuid);

        if (session != null && event.getView().getTopInventory() == session.getInventory()) {
            try {
                if (isMenuOwnerEnabled(session.getAbstractMenu())) {
                    session.getAbstractMenu().onClose(session.getPlayerSnapshot(), session.getPlayer(), session.getInventory());
                }
            } finally {
                session.setClosed(true);
                activeSessions.remove(uuid, session);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();

        MenuSession session = activeSessions.remove(uuid);
        if (session != null) session.setClosed(true);
        openTickets.remove(uuid);
    }

    private CompletableFuture<Optional<UUID>> uuidOf(PlayerSnapshot snapshot) {
        return playerResolver.getPlayer(snapshot)
                .thenApply(player -> {
                    if (player != null && player.isOnline()) {
                        return Optional.of(player.getUniqueId());
                    }
                    return Optional.<UUID>empty();
                })
                .exceptionally(ex -> {
                    log.warn("Не удалось получить UUID для {}", snapshot, ex);
                    return Optional.empty();
                });
    }

    private CompletableFuture<Void> runSyncAsync(Runnable task) {
        return mainThread.submit(() -> {
            task.run();
            return null;
        });
    }

    private void tick() {
        currentTick++;

        MenuTaskState state;

        while ((state = queue.peek()) != null &&
                state.getNextRun() <= currentTick) {

            queue.poll();

            MenuSession session = state.getSession();

            if (session.isClosed() || !isMenuOwnerEnabled(session.getAbstractMenu())) {
                continue;
            }

            try {
                state.run(session);
            } catch (Exception ex) {
                log.warn(
                        "Ошибка выполнения MenuTask {}",
                        state.getTask().getClass().getName(),
                        ex
                );
            }

            if (state.getTask().getPeriod() > 0) {
                state.scheduleNext();
                queue.offer(state);
            }
        }
    }
}