package com.ontadev.libs.installer;

import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

final class HotLoadCommands {
    private HotLoadCommands() {
    }

    static boolean refresh(Collection<? extends Player> players, Logger logger) {
        boolean refreshed = true;
        for (Player player : List.copyOf(players)) {
            try {
                player.updateCommands();
            } catch (RuntimeException | LinkageError e) {
                logger.log(Level.WARNING, "Не удалось обновить команды для " + player.getName(), e);
                refreshed = false;
            }
        }
        return refreshed;
    }
}
