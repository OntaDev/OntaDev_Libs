package com.ontadev.libs.multiverse.model;

import lombok.Value;
import org.bukkit.Location;
import org.bukkit.World;

/** Координаты и углы взгляда, независимые от мира. */
@Value
public class WorldPosition {
    double x;
    double y;
    double z;
    float yaw;
    float pitch;

    public static WorldPosition from(Location location) {
        return new WorldPosition(location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch());
    }

    public Location toLocation(World world) {
        return new Location(world, x, y, z, yaw, pitch);
    }
}
