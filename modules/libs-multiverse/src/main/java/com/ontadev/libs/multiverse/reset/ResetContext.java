package com.ontadev.libs.multiverse.reset;

import com.ontadev.libs.multiverse.model.WorldInstance;
import com.ontadev.libs.multiverse.schematic.Schematic;
import org.bukkit.World;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Доступ к миру и восстановлению снимка. */
public interface ResetContext {
    WorldInstance getInstance();
    World getWorld();

    default Optional<Schematic> getSchematic() {
        return Optional.ofNullable(getInstance().getSettings().getSchematic());
    }

    CompletableFuture<Void> restore(RegionSnapshot snapshot);
}
