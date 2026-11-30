<!--suppress ALL -->
# OntaDev_Libs

Библиотека для Paper/Bukkit-плагинов: DI-контейнер с автосканированием, ORM на JDBI с поддержкой 4 диалектов, система меню с анимацией через задачи, сообщения на MiniMessage, YAML-конфиги и управление временными мирами.

Распространяется как отдельный Bukkit-плагин, а не как обычная Maven-библиотека - остальные плагины подключаются к нему как к рантайм-зависимости и получают DI, ORM и меню через общий `PluginIoC`.

## Требования

- Java 11+
- Paper/Spigot 1.16.5+ (`api-version: 1.16`)
- Maven

## Установка

`plugin.yml` вашего плагина:

```yaml
depend: [OntaDev_Libs]
```

Для компиляции нужен jar библиотеки (GitHub Releases) в classpath как `provided`-зависимость:

```bash
mvn install:install-file -Dfile=OntaDev_Libs.jar -DgroupId=com.ontadev -DartifactId=libs -Dversion=X.Y.Z -Dpackaging=jar
```

```xml
<dependency>
    <groupId>com.ontadev</groupId>
    <artifactId>libs</artifactId>
    <version>X.Y.Z</version>
    <scope>provided</scope>
</dependency>
```

## Сборка из исходников

Команда `mvn clean install` из корня собирает Maven-модули и создаёт
`target/OntaDev_Libs.jar`. Финальный модуль `libs` сохраняет координаты
`com.ontadev:libs` и включает остальные модули в серверный JAR.

У каждого модуля свой POM и каталоги `src/main/java` и `src/test/java`
в `modules/`. Серверный `plugin.yml` находится в `modules/libs/src/main/resources`.
Для сборки одного модуля с зависимостями
можно использовать, например, `mvn -pl modules/libs-menu -am test`.

## Быстрый старт

Главный класс плагина наследует `OntaDev_Template`:

```java
public final class MyPlugin extends OntaDev_Template {
    @Override
    public void onPluginEnable(PluginIoC pluginIoC) {
        // плагин готов, IoC-контейнер уже инициализирован
    }
}
```

При старте `OntaDev_Template` создаёт `PluginIoC`, сканирует все классы плагина (`AnnotationScanner`, на основе ClassGraph) и создаёт компоненты, помеченные стереотип-аннотациями. Никакой ручной регистрации бинов не нужно - достаточно аннотации на классе.

## IoC-контейнер

### Стереотипы

Класс становится компонентом (создаётся и живёт в контейнере), если помечен одной из аннотаций:

| Аннотация | Назначение |
|---|---|
| `@Service` | обычный сервис |
| `@Component` | компонент общего назначения |
| `@Repository` | компонент уровня доступа к данным (не путать с ORM-репозиториями ниже) |
| `@Lazy` | откладывает создание `@Service` или `@Component` до первого запроса |
| `@Config` | класс настроек, автоматически загружается через `YamlConfigLoader` перед созданием |
| `@RegisterCommand` | наследник `AbstractCommand`, автоматически регистрируется в Bukkit |
| `@Menu` | наследник `AbstractMenu`, автоматически регистрируется в `MenuManager` |

`@AutoListener` в этот список не входит - в отличие от остальных, сама по себе она **не создаёт бин**. Это наследник `Listener`, который автоматически регистрируется через `Bukkit.getPluginManager()`, но только когда контейнер и так создаёт экземпляр класса - `AutoListenerHandler` не вызывает `registerComponent`, а лишь навешивает регистрацию слушателя на `postCreate`. Класс, помеченный только `@AutoListener`, контейнер не инстанцирует и слушатель зарегистрирован не будет - добавляйте `@AutoListener` вместе с одним из стереотипов выше (обычно `@Component` или `@Service`):

```java
@Component
@AutoListener
public class JoinListener implements Listener {
    @EventHandler
    public void onJoin(PlayerJoinEvent event) { }
}
```

```java
@Service
public class RewardService {
    private final EconomyRepository economy;

    public RewardService(EconomyRepository economy) {
        this.economy = economy;
    }
}
```

Порядок инициализации компонентов вычисляется автоматически: `IoCContainer` строит граф зависимостей по конструкторам и топологически сортирует его. Циклическая зависимость между компонентами приводит к `IllegalStateException` при старте - если цикл нужен намеренно, разрывайте его через `Provider<T>` (см. ниже).

### @Inject

`@Inject` работает в двух местах:

Выбор конструктора, если их несколько:

```java
public class RewardService {
    public RewardService() { }

    @Inject
    public RewardService(EconomyRepository economy) { }
}
```

Инъекция поля (нужен зарегистрированный `InjectFieldHandler`, он уже стоит по умолчанию):

```java
@Service
public class RewardService {
    @Inject
    private EconomyRepository economy;
}
```

### Provider\<T\> (ленивая загрузка)

Параметр или поле типа `Provider<X>` не создаёт `X` сразу - только при вызове `.get()`. Это разрывает циклы зависимостей и откладывает дорогое создание объекта до реального использования:

```java
@Service
public class ReportGenerator {
    private final Provider<HeavyPdfEngine> engine;

    public ReportGenerator(Provider<HeavyPdfEngine> engine) {
        this.engine = engine;
    }

    public void generate() {
        engine.get().render(); // HeavyPdfEngine создаётся именно тут
    }
}
```

`Provider<X>` не участвует в графе зависимостей - раз он не форсирует создание `X`, он и не должен навязывать порядок инициализации.

### Ручное получение компонентов

```java
MyService service = pluginIoC.get(MyService.class);
```

## Миры и схематики

Модуль `libs-multiverse` входит в серверный JAR. Для предзагрузки чанков он использует API Paper. Полный цикл проверен на Paper 1.16.5 build 794. Устанавливать Multiverse-Core не требуется.

Плагины на `OntaDev_Template` могут получить через IoC четыре сервиса:

| Сервис | Назначение |
| --- | --- |
| `WorldService` | Создание, загрузка, выгрузка, предзагрузка чанков и удаление управляемых миров |
| `SchematicService` | Фоновая загрузка и кеширование Sponge `.schem` v2/v3 |
| `WorldResetService` | Снимки регионов и восстановление блоков по тикам |
| `WorldPoolService` | Резерв готовых миров, очередь аренды и повторная выдача после восстановления |

### Создание мира

Пример использует сервисы из IoC и экземпляр плагина `plugin`:

```java
CompletableFuture<WorldInstance> creation = schematics.load(path)
        .thenCompose(schematic -> worlds.create(plugin, WorldSettings.builder()
                .name("arena_1")
                .temporary(true)
                .schematic(schematic)
                .offset(new BlockPosition(0, 64, 0))
                .build()));
```

Без схематики и пользовательского генератора создаётся пустой мир. `offset` задаёт минимальный угол схематики в мире. Чтобы применить смещение из файла относительно точки вставки, вычислите угол через `schematic.minimumAt(anchor)`. Методы `toLocal(location, minimum)` и `toWorld(position, minimum)` переводят координаты между схемой и миром.

`create()` можно вызвать из любого потока. Подготовка каталога выполняется в фоне, создание мира и `initializer` выполняются в основном потоке. Если задан `preloadRegion`, предзагружается этот регион. Для мира со схемой по умолчанию используются её границы. Предзагрузка использует до двух одновременных запросов Paper на весь сервис. Будущее завершается после предзагрузки и `initializer`, когда мир в состоянии `READY`.

Остальные операции с мирами и пулами вызывайте в основном потоке. Для переноса продолжения используйте `thenAcceptAsync(action, mainThreadExecutor)`. В основном потоке не ждите `Future` через `join()` или `get()`.

### Пул арен

Пример с готовой `schematic` и снимком `floorSnapshot`, снятым через `WorldResetService.snapshot()` по координатам игровой площадки:

```java
WorldPool pool = pools.create(plugin, WorldPoolSettings.builder()
        .id("spleef")
        .minReady(2)
        .maxWorlds(4)
        .maxConcurrentCreations(1)
        .worldFactory(index -> WorldSettings.builder()
                .name("myplugin_spleef_" + index)
                .schematic(schematic)
                .offset(new BlockPosition(0, 64, 0))
                .build())
        .resetPlan(ResetPlan.builder().region(floorSnapshot).build())
        .build());

CompletableFuture<WorldLease> request = pool.acquire(Duration.ofSeconds(30));
```

Используйте уникальные имена миров. Снимок хранит блоки в координатах мира, поэтому площадка во всех экземплярах должна размещаться одинаково. Выведите игроков перед `lease.release()` или `lease.discard()`. При успешном восстановлении мир возвращается в пул. `discard()` отправляет мир на удаление.

Импорт схем поддерживает обычные блоки. Файлы с данными сущностей или блочных сущностей отклоняются. Снимки учитывают воздух, а восстановление записывает отличающиеся состояния без физики. NBT блоков в снимок не входит.

`WorldService.deleteAll(plugin)` сначала закрывает пулы владельца и ждёт возврата аренд, затем удаляет временные миры. При отключении владельца активное создание прерывается. Перед выгрузкой сервис ждёт уже запущенные запросы чанков. При старте сервер очищает незагруженные каталоги с маркерами временных миров.

## ORM

Собственный слой поверх JDBI Core (не SqlObject): аннотации сущностей, автогенерация схемы, `@Query`/`@Modifying` для произвольного SQL, `returnable` `save()`. Поддерживаемые диалекты: MySQL, PostgreSQL, H2 (встроенная БД по умолчанию).

### Сущность

```java
@Getter
@Setter
@Entity
@Table("users")
public class User {
    @Id
    @GeneratedValue
    private Long id;

    @Column
    private String name;

    @Column(nullable = false, unique = true)
    private UUID externalId;

    @Column(type = "TEXT")
    private Map<String, String> metadata;
}
```

- `@Id` - первичный ключ. Тип поля обязан быть wrapper-классом (`Long`, не `long`) - иначе `save()` не отличит "id не задан" от "id равен 0".
- `@GeneratedValue` - автоинкремент. Без него `save()` ждёт, что вы задали id сами (бизнес-ключ, UUID и т.п.).
- `@Column(type = "...")` - явный SQL-тип, обязателен для полей, чей Java-тип не покрыт автоопределением (см. адаптеры типов ниже).

Таблица создаётся автоматически при первом обращении к репозиторию - под конкретный диалект (`Dialect`), определяемый по JDBC URL.

### Репозиторий

Интерфейс, наследующий `OrmRepository<T, ID>`, находится автосканированием и превращается в proxy-реализацию без единой строчки кода:

```java
public interface UserRepository extends OrmRepository<User, Long> {

    @Query("SELECT * FROM users WHERE name = ?")
    Optional<User> findByName(String name);

    @Query("SELECT * FROM users WHERE name = ?")
    List<User> findAllByName(String name);

    @Modifying("DELETE FROM users WHERE id = ?")
    void deleteById(Long id);
}
```

Правила биндинга параметров:

- SQL с `?` - позиционные аргументы, по порядку.
- SQL с `:name` - именованные (`org.jdbi.v3.sqlobject.customizer.Bind`), имя параметра метода читается через `-parameters` (уже включено в `pom.xml`) либо задаётся явно через `@Bind("name")`.

Возвращаемые типы `@Query`:

- `T` - бросает `NoResultException`, если строки нет.
- `Optional<T>` - пустой `Optional`, если строки нет.
- `List<T>` / `Iterable<T>` - список найденных строк.
- Любой из вариантов можно обернуть в `CompletableFuture<...>` вместе с `@Async` - выполнится на отдельном пуле потоков.

`save()` из `OrmRepository<T, ID>` уже реализован и ничего писать не нужно:

```java
User user = new User();
user.setName("Notch");

User saved = repository.save(user); // id проставлен автоматически
```

Логика `save()`:

- id не задан и сущность с `@GeneratedValue` - `INSERT`, id считывается из `RETURN_GENERATED_KEYS` и проставляется в сущность.
- id задан и сущность с `@GeneratedValue` - `UPDATE` (предполагается, что запись уже существует).
- id задан и сущность без `@GeneratedValue` (бизнес-ключ) - проверка существования, затем `INSERT` либо `UPDATE`.

### Адаптеры типов

JDBI Core сам умеет `String`, числа, `boolean`, `BigDecimal`, дату-время, `enum`. Библиотека добавляет:

- `UuidTypeAdapter` - `UUID` всегда пишется и читается как строка (`VARCHAR(36)`), а не через `setObject`, одинаково на всех 4 диалектах.
- `JsonTypeAdapter` - любой Java-тип, не покрытый встроенными обработчиками (списки, `Map`, вложенные DTO), сериализуется в JSON через Gson. Требует явного `@Column(type = "TEXT")`.

## Система меню

### Меню

```java
@Menu
public class ShopMenu extends AbstractMenu {

    @Override
    public Message title(PlayerSnapshot snapshot) {
        return new Message("Магазин");
    }

    @Override
    public int size() {
        return 27;
    }

    @Override
    public Map<Integer, ItemModel> staticItems() {
        Map<Integer, ItemModel> items = new HashMap<>();

        ItemModel diamond = ItemModel.builder()
                .material(Material.DIAMOND)
                .name(new Message("Алмаз"))
                .build();
        diamond.onInteraction((player, event) -> player.sendMessage("Клик!"), InteractionType.LEFT_CLICK);

        items.put(13, diamond);
        return items;
    }
}
```

- `staticItems()` - предметы, общие для всех зрителей меню. Рассчитываются и кэшируются один раз при регистрации меню.
- `dynamicItems(PlayerSnapshot)` - предметы, зависящие от конкретного игрока (баланс, кулдауны и т.п.). Слот из `dynamicItems` перекрывает тот же слот из `staticItems`.
- `refreshPeriod()` - если > 0, `dynamicItems` пересчитывается для сессии каждые N тиков.
- `tasks()` - список `MenuTask`, запускаемых при открытии меню и отменяемых при закрытии.

Открытие/закрытие:

```java
menu.open(player);
menu.close(snapshot);
```

### Клики по предметам

Обработчики регистрируются на уже собранном `ItemModel` (это не часть билдера) и возвращают `this` для цепочки вызовов:

```java
ItemModel emerald = ItemModel.builder()
        .material(Material.EMERALD)
        .cancelClick(true) // по умолчанию true - предмет нельзя вытащить из меню
        .build();

emerald.onInteraction((player, event) -> { /* обычный клик */ }, InteractionType.LEFT_CLICK, InteractionType.RIGHT_CLICK)
        .onAnyInteraction((player, event) -> { /* всё остальное */ });
```

### Отложенные задачи (`MenuTask`)

```java
// раз в секунду (20 тиков) меняет предмет в слоте 0 - например, кадр анимации
MenuTask.every(20L, session -> session.getInventory().setItem(0, new ItemStack(Material.TORCH)));

// один раз через 5 секунд закрывает меню
MenuTask.once(100L, session -> session.getAbstractMenu().close(session.getPlayerSnapshot()));
```

Обе задачи выполняются через общий тикер `MenuManagerImpl` (раз в тик), а не через отдельный `BukkitRunnable` на задачу, и автоматически снимаются при закрытии меню.

## Сообщения

`Message` хранит текст с MiniMessage-разметкой, `Placeholders` - подстановки:

```java
Message message = new Message("<gold>Привет, <name>!</gold>");

message.send(player, Placeholders.of("name", player.getName()));
```

- `Message` умеет строиться из `String...`, `List<String>`, готовых `Component`.
- Плейсхолдер в тексте - `<key>`, подставляется через `Placeholders.of(key, values...)` или `.add(key, values...)`.
- Отправка: `send(Player)`, `send(CommandSender)`, `send(UUID)`, `sendActionBar(Audience)` - все уходят на главный поток автоматически, даже если вызваны асинхронно.

## Конфиги

```java
@Getter
@Setter
@Config
public class MySettings extends YamlConfig {
    private int maxHomes = 5;
    private String prefix = "&7[Plugin]";

    @Override
    public String getFileName() {
        return "settings";
    }
}
```

Помеченный `@Config` класс - обычный компонент: создаётся автоматически при старте, файл `settings.yml` читается или создаётся с значениями по умолчанию. Изменения сохраняются вызовом `save()`:

```java
settings.setMaxHomes(10);
settings.save();
```

`save()` снимает значения при вызове и ставит запись в выделенную последовательную
I/O-очередь загрузчика. YAML, слияние комментариев и атомарная замена файла выполняются
в рабочем потоке. Ошибки `save()` пишутся в лог; для контроля результата используйте:

```java
settings.saveAsync().whenComplete((ignored, error) -> {
    if (error != null) getLogger().log(Level.SEVERE, "Не удалось сохранить настройки", error);
});
```

Неблокирующее перечитывание файла без замены внедрённого IoC-объекта:

```java
settings.reloadAsync().whenComplete((ignored, error) -> {
    if (error != null) getLogger().log(Level.SEVERE, "Не удалось перечитать настройки", error);
});
```

Для загрузчиков из `PluginIoC` чтение выполняется в I/O-потоке, десериализация и
`applyFrom()` — в основном потоке Bukkit. Future завершается после применения.
При ошибке YAML текущие значения остаются прежними. Не вызывайте `join()`/`get()`
в основном потоке для `reloadAsync()`: применение тоже требует основного потока.
Последующие обращения к Bukkit из других потоков нужно планировать через scheduler.

Старые сигнатуры сохранены для собранных плагинов: `reload()` и
`YamlConfigLoader.saveConfig()` остаются блокирующими. Первичная загрузка через IoC
также синхронна, поскольку настройки нужны при создании компонентов.
`saveAllAsync()` сохраняет кешированные конфиги, `flushAsync()` ждёт окончания ранее
поставленных I/O-операций, но не main-thread callbacks и не подменяет обработку ошибок
отдельных операций. На отключении `PluginIoC` дожидается записей и закрывает очередь;
незавершённые async reload завершаются ошибкой. Очередь ограничена 1024 задачами.

При ручном создании `YamlConfigLoader` передайте третьим аргументом executor,
который применяет reload в нужном потоке. Двухаргументный конструктор не привязан
к Bukkit: его async reload применяется в рабочем потоке. Загрузчик реализует
`AutoCloseable`, поэтому вне `PluginIoC` его нужно закрывать самостоятельно.

### Комментарии при создании конфига

```java
import com.ontadev.libs.config.Comment;

@Comment("Максимальное количество подключений\nИзменяется без перезапуска")
private int maxConnections = 10;
```

При создании YAML из класса `@Comment` добавляет комментарий перед ключом.
Поддерживаются многострочный текст, `@SerializedName`, унаследованные поля
и вложенные объекты. Если YAML есть в ресурсах, он копируется как есть:
аннотации комментариев из класса не применяются. При последующих сохранениях
аннотации повторно не применяются, существующие комментарии сохраняются.

### Сохранение комментариев

Публичный API остался прежним: для сохранения по-прежнему используется
`config.save()`. Внутри библиотека объединяет новое состояние Java-объекта с
существующим YAML-деревом.

При сохранении сохраняются:

- комментарии перед ключами и секциями;
- inline-комментарии после значений;
- комментарии внутри вложенных секций и списков;
- неизвестные Java-классу ключи;
- существующий порядок ключей — новые параметры добавляются в конец секции.

Списки обновляются по индексам: комментарии существующих элементов сохраняются,
новые элементы добавляются, удалённые элементы удаляются. Представление YAML
может быть немного нормализовано сериализатором (кавычки, отступы или стиль
списка), но комментарии и данные не теряются.

Запись безопасная: сначала создаётся временный файл в той же директории, затем он
атомарно заменяет основной. При ошибке сериализации или записи исходный конфиг
остаётся нетронутым.

Comment-aware SnakeYAML 1.33 изолирован внутри JAR в пакете
`com.ontadev.libs.shaded.snakeyaml` и не конфликтует с версией SnakeYAML из
Paper, включая Paper 1.16.5.

Новые поля, добавленные в класс после первого запуска, автоматически дописываются в существующий YAML-файл при следующей загрузке.

## Сборка

```bash
mvn clean package
```

Собирает shaded jar (`maven-shade-plugin`) со всеми зависимостями, кроме `provided` (Paper API, Adventure, LuckPerms - их даёт сервер). Тесты гоняются на реальном H2 и, если доступны без Docker, embedded Postgres/MariaDB - при недоступности движка на текущей платформе такие тесты сами помечаются skipped, а не валят сборку.

### Инициализация через @PostConstruct

```java
@PostConstruct
private void initialize() {
    // Поля с @Inject уже заполнены
}
```

Импорт: `com.ontadev.libs.ioc.annotation.lifecycle.PostConstruct`.
Метод вызывается при инициализации IoC после внедрения полей всех экземпляров.
Требования: нестатический метод без аргументов с результатом `void`.
Обрабатываются методы, объявленные в классе экземпляра, включая `private`.
Каждый метод вызывается один раз для экземпляра. Порядок вызовов не задан.
Ошибка метода прерывает инициализацию контейнера.

### ProtocolLib в IoC

`OntaDev_Libs.registerAddons()` регистрирует API LuckPerms и, если ProtocolLib включён
и API готово, `ProtocolManager` в общем `AddonProvider`.
Его можно получить через конструктор с `@Inject` или поле с `@Inject`.
Если ProtocolLib отсутствует, менеджер не регистрируется.
Компонентам, которым нужен ProtocolLib, требуется установленный плагин.
ProtocolLib подключён со scope `provided` и не включается в JAR библиотеки.

### Регистрация аддонов

Template вызывает `registerAddons()` в `onEnable` до инициализации компонентов:

```java
@Override
protected void registerAddons(AddonProvider addons) {
    addons.registerAddon(MyApi.class, "MyAddon", true);
    if (getServer().getPluginManager().isPluginEnabled("OptionalAddon")) {
        addons.registerAddon(OptionalAddon::getApi, OptionalApi.class, false);
    }
}
```

Импорт: `com.ontadev.libs.service.AddonProvider`.
Реестр общий для плагинов. Найденное API кешируется по типу; повторный вызов
не обращается к ServicesManager или supplier. Отсутствующее API не кешируется.
Параметр `required` включает исключение при отсутствии API.
Проверка наличия необязательного плагина выполняется до обращения к его классам.

Найденные API регистрируются в каждом PluginIoC перед инициализацией компонентов.
Уже инициализированные контейнеры при добавлении новых API не обновляются.
Локальные объекты плагина регистрируются через его PluginIoC, а не общий реестр.

### Метрики bStats

Для плагина на `OntaDev_Template` задайте его ID на bStats и добавьте графики:

```java
import com.ontadev.libs.metrics.PluginMetrics;
import com.ontadev.libs.ioc.PluginIoC;

@Override
protected int getBStatsId() {
    return 12345; // ID вашего плагина на bStats
}

@Override
protected void registerMetrics(PluginMetrics metrics, PluginIoC pluginIoC) {
    metrics.addSimplePie("storage", () -> "sqlite")
           .addSingleLineChart("active_quests", () -> questService.getActiveCount());
}
```

`registerMetrics()` вызывается после инициализации IoC, перед его onEnable-обработчиками
и `onPluginEnable()`.
ID и графики нужно создать на bstats.org; ID графика на сайте должен совпадать с кодом.
Поддерживаются SimplePie, AdvancedPie, DrilldownPie, SingleLineChart, MultiLineChart,
SimpleBarChart и AdvancedBarChart через соответствующие методы `add...`.

`PluginMetrics` создаётся и регистрируется в IoC до инициализации компонентов.
При положительном ID метрики доступны для внедрения в конструкторы, поля и `@PostConstruct`.
Графики можно добавлять через `registerMetrics()` или полученный из IoC экземпляр.
У каждого плагина собственный экземпляр. По умолчанию ID равен 0: bStats не создаётся,
`registerMetrics()` не вызывается, в IoC метрики не регистрируются.
Неположительный ID в template отключает метрики.
Для OntaDev_Libs используется ID `35438`.

Данные графиков запрашиваются при сборе статистики в основном потоке Bukkit.
Глобальная настройка `plugins/bStats/config.yml` сохраняет возможность отключить отправку.
При отключении плагина планировщик метрик останавливается, в том числе при ошибке shutdown-хука.
bStats включается в JAR с relocation `org.bstats` в `com.ontadev.libs.shaded.bstats`.
Плагинам, использующим `PluginMetrics`, отдельно подключать bStats не требуется.

### Ленивые сервисы и компоненты

```java
import com.ontadev.libs.ioc.annotation.common.Lazy;
import com.ontadev.libs.ioc.annotation.stereotype.Service;

@Service
@Lazy
public class ReportService {
    // @Inject, @PostConstruct и @Shutdown обрабатываются при первом запросе
}
```

`@Lazy` откладывает создание `@Service` или `@Component`, сохраняя один экземпляр
на контейнер. Поддерживается также на интерфейсе с этими аннотациями при одной реализации.
Аннотация сама по себе не регистрирует компонент.

Для отложенной зависимости используйте существующий `Provider<T>`:

```java
@Inject
private Provider<ReportService> reports;

public void generateReport() {
    ReportService service = reports.get();
}
```

Импорт Provider: `com.ontadev.libs.ioc.Provider`.
Прямое внедрение `ReportService` создаёт его при инициализации получателя.
`Provider<ReportService>` создаёт бин при первом `get()`. Вызовы `get()` и `create()`
возвращают тот же экземпляр.

После запуска контейнера первый запрос выполняет конструктор, внедрение полей,
`@PostConstruct` и регистрацию `@Shutdown` до возврата бина.
Если бин понадобился во время запуска, его поля и методы обрабатываются в фазах
инициализации контейнера. Методы не обрабатываются повторно через другой тип регистрации.
Для созданного бина регистрируется shutdown-хук; для неиспользованного бина он отсутствует.
При ошибке создания или `@PostConstruct` новый бин не остаётся в кеше, запрос можно повторить.

Команды, слушатели, меню, конфиги и репозитории продолжают создаваться на старте,
даже если на классе дополнительно стоит `@Lazy`.
Первый запрос выполняется в вызывающем потоке; для Bukkit используйте основной поток сервера.
