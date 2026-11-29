// OntaDev_Libs Plugin
// Авторские права (c) 2026 OntaDev
// Лицензия: MIT

package com.ontadev.libs.message;

import com.ontadev.libs.util.MainThreadExecutor;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/**
 * Статический диспетчер выполнения задач в основном потоке Bukkit.
 * Инициализируется один раз через load(plugin), обычно вместе с Message.load().
 */
public final class MessageDispatcher {

    private static volatile MainThreadExecutor executor;

    private MessageDispatcher() {
    }

    public static void load(@NotNull Plugin plugin) {
        executor = new MainThreadExecutor(plugin);
    }

    public static void runOnMain(@NotNull Runnable task) {
        executor.execute(task);
    }
}
