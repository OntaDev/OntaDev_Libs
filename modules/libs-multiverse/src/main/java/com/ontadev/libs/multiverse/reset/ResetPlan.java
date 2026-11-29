package com.ontadev.libs.multiverse.reset;

import lombok.Getter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Неизменяемый список действий восстановления. */
public final class ResetPlan {
    private static final int MAX_ACTIONS = 64;
    @Getter private final List<ResetAction> actions;

    private ResetPlan(List<ResetAction> actions) {
        this.actions = List.copyOf(actions);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final List<ResetAction> actions = new ArrayList<>();

        public Builder region(RegionSnapshot snapshot) {
            Objects.requireNonNull(snapshot);
            return customAsync(context -> context.restore(snapshot));
        }

        public Builder removeEntities(Predicate<Entity> filter) {
            Objects.requireNonNull(filter);
            return custom(context -> {
                for (Entity entity : context.getWorld().getEntities()) {
                    if (!(entity instanceof Player) && filter.test(entity)) entity.remove();
                }
            });
        }

        public Builder custom(Consumer<ResetContext> action) {
            Objects.requireNonNull(action);
            return customAsync(context -> {
                action.accept(context);
                return CompletableFuture.completedFuture(null);
            });
        }

        public Builder customAsync(ResetAction action) {
            if (actions.size() >= MAX_ACTIONS) throw new IllegalStateException("Too many reset actions");
            actions.add(Objects.requireNonNull(action));
            return this;
        }

        public ResetPlan build() {
            return new ResetPlan(actions);
        }
    }
}
