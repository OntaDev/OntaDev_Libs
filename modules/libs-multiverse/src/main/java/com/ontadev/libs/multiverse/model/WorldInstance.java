package com.ontadev.libs.multiverse.model;

import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.UUID;

/** Управляемый мир. Состояние меняет WorldService. */
public interface WorldInstance {
    UUID getId();
    Plugin getOwner();
    String getName();
    WorldSettings getSettings();
    WorldState getState();
    long getCreatedAt();
    World requireWorld();
    boolean isLoaded();

    default boolean isAvailable() {
        return getState() == WorldState.READY;
    }
}
