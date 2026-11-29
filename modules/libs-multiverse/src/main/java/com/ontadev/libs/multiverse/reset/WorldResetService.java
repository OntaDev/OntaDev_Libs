package com.ontadev.libs.multiverse.reset;

import com.ontadev.libs.multiverse.model.BlockPosition;
import com.ontadev.libs.multiverse.model.CuboidRegion;
import com.ontadev.libs.multiverse.model.WorldInstance;
import com.ontadev.libs.multiverse.schematic.Schematic;

import java.util.concurrent.CompletableFuture;

/** Снимки и восстановление регионов. Вызывать из основного потока Bukkit. */
public interface WorldResetService {
    /** Считывает регион по тикам. На время снимка остановите изменения в регионе. */
    CompletableFuture<RegionSnapshot> snapshot(WorldInstance instance, CuboidRegion region);

    /** Восстанавливает снимок в тех же координатах. */
    CompletableFuture<Void> restore(WorldInstance instance, RegionSnapshot snapshot);

    /** Восстанавливает блоки из схематики. Смещение задаёт её минимальный угол в мире. */
    CompletableFuture<Void> restore(WorldInstance instance, Schematic schematic, CuboidRegion region, BlockPosition offset);

    /** Выполняет план в мире без игроков. */
    CompletableFuture<Void> reset(WorldInstance instance, ResetPlan plan);
}
