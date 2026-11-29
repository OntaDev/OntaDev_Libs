package com.ontadev.libs.multiverse.model;

import com.ontadev.libs.multiverse.schematic.Schematic;
import lombok.Builder;
import lombok.Value;
import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.generator.ChunkGenerator;

import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Без генератора и схематики создаётся пустой мир. */
@Value
@Builder
public class WorldSettings {
    String name;
    @Builder.Default World.Environment environment = World.Environment.NORMAL;
    @Builder.Default long seed = 0;
    ChunkGenerator generator;
    Schematic schematic;
    @Builder.Default BlockPosition offset = new BlockPosition(0, 64, 0);
    @Builder.Default boolean autoSave = false;
    @Builder.Default boolean keepSpawnInMemory = false;
    @Builder.Default boolean temporary = true;
    @Builder.Default Map<GameRule<?>, Object> gameRules = Map.of();
    CuboidRegion preloadRegion;
    @Builder.Default Consumer<World> initializer = world -> {};

    private WorldSettings(String name, World.Environment environment, long seed, ChunkGenerator generator,
                          Schematic schematic, BlockPosition offset,
                          boolean autoSave, boolean keepSpawnInMemory, boolean temporary,
                          Map<GameRule<?>, Object> gameRules, CuboidRegion preloadRegion, Consumer<World> initializer) {
        if (name == null || !name.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("Invalid world name: " + name);
        }
        this.name = name;
        this.environment = Objects.requireNonNull(environment);
        this.seed = seed;
        if (generator != null && schematic != null) {
            throw new IllegalArgumentException("Select either a generator or a schematic");
        }
        this.generator = generator;
        this.schematic = schematic;
        this.offset = Objects.requireNonNull(offset);
        this.autoSave = autoSave;
        this.keepSpawnInMemory = keepSpawnInMemory;
        this.temporary = temporary;
        this.gameRules = Map.copyOf(gameRules);
        this.gameRules.forEach((rule, value) -> rule.getType().cast(value));
        this.preloadRegion = preloadRegion;
        this.initializer = Objects.requireNonNull(initializer);
    }
}
