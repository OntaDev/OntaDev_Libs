// OntaDev_Libs Plugin
// Авторские права (c) 2026 OntaDev
// Лицензия: MIT

package com.ontadev.libs.player;

import com.ontadev.libs.util.MainThreadExecutor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

public class PlayerResolver {
    private final MainThreadExecutor executor;

    public PlayerResolver(JavaPlugin plugin) {
        executor = new MainThreadExecutor(plugin);
    }

    public PlayerSnapshot getPlayerSnapshot(@NotNull Player player) {
        return new PlayerSnapshot(
                player.getUniqueId(),
                player.getName()
        );
    }

    public CompletableFuture<Player> getPlayer(PlayerSnapshot snapshot) {
        return executor.submit(() -> Bukkit.getPlayer(snapshot.uuid()));
    }
}
