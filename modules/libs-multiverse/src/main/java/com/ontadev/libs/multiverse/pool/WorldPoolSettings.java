package com.ontadev.libs.multiverse.pool;

import com.ontadev.libs.multiverse.model.WorldSettings;
import com.ontadev.libs.multiverse.reset.ResetPlan;
import lombok.Builder;
import lombok.Value;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Function;

/** Размер резерва, лимиты создания и правила восстановления миров. */
@Value
@Builder
public class WorldPoolSettings {
    String id;
    int minReady;
    int maxWorlds;
    @Builder.Default int maxConcurrentCreations = 1;
    @Builder.Default Duration idleTimeout = Duration.ofMinutes(5);
    Function<Integer, WorldSettings> worldFactory;
    ResetPlan resetPlan;

    private WorldPoolSettings(String id, int minReady, int maxWorlds, int maxConcurrentCreations,
                              Duration idleTimeout, Function<Integer, WorldSettings> worldFactory, ResetPlan resetPlan) {
        if (id == null || id.isBlank() || minReady < 0 || maxWorlds <= 0 || minReady > maxWorlds
                || maxConcurrentCreations <= 0 || Objects.requireNonNull(idleTimeout).isNegative()) {
            throw new IllegalArgumentException("Invalid world pool settings");
        }
        this.id = id;
        this.minReady = minReady;
        this.maxWorlds = maxWorlds;
        this.maxConcurrentCreations = maxConcurrentCreations;
        this.idleTimeout = idleTimeout;
        this.worldFactory = Objects.requireNonNull(worldFactory);
        this.resetPlan = Objects.requireNonNull(resetPlan);
    }
}
