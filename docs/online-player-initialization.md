# Инициализация игроков при включении плагина

После подготовки сервисов обработайте уже подключённых игроков через
`getServer().getOnlinePlayers()`. Для новых игроков вызовите тот же метод из
обычного `PlayerJoinEvent`. Для этого не нужен API Libs, а установщик не
имитирует вход.

```java
import java.util.ArrayList;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class ExamplePlugin extends JavaPlugin implements Listener {
    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        for (Player player : new ArrayList<>(getServer().getOnlinePlayers())) {
            initializePlayer(player);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        initializePlayer(event.getPlayer());
    }

    private void initializePlayer(Player player) {
        // Подготовить состояние игрока для этого плагина.
    }
}
```

Работайте с игроками на основном потоке. Если инициализация отдельного
игрока может завершиться ошибкой, обработайте её внутри своего плагина.

В наследнике `OntaDev_Template` выполните обход в
`onPluginEnable(PluginIoC)` после получения нужных компонентов. Используйте
общий метод для инициализации состояния, а не для действий, которые должны
происходить только при настоящем входе: приветствия, награды за первый вход
или выдача стартового набора. Запросы к БД выполняйте асинхронно и перед
применением результата проверяйте, что игрок всё ещё в той же сессии.
