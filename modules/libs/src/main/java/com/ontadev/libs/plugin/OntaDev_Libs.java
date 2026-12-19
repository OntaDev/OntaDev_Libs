// OntaDev_Libs Plugin
// Авторские права (c) 2025 OntaDev
// Лицензия: MIT
package com.ontadev.libs.plugin;

import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.ontadev.libs.installer.PluginInstaller;
import com.ontadev.libs.metrics.PluginMetrics;
import com.ontadev.libs.multiverse.pool.BukkitWorldPoolService;
import com.ontadev.libs.multiverse.pool.WorldPoolService;
import com.ontadev.libs.multiverse.reset.WorldResetService;
import com.ontadev.libs.multiverse.schematic.SchematicService;
import com.ontadev.libs.multiverse.service.BukkitWorldService;
import com.ontadev.libs.multiverse.service.WorldService;
import com.ontadev.libs.service.AddonProvider;
import net.luckperms.api.LuckPerms;
import com.ontadev.libs.config.SettingsConfig;
import com.ontadev.libs.config.YamlConfigLoader;
import com.ontadev.libs.ioc.IoCContainer;
import com.ontadev.libs.ioc.PluginIoC;
import com.ontadev.libs.menu.MenuManagerImpl;
import com.ontadev.libs.menu.manager.MenuManager;
import com.ontadev.libs.message.Message;
import com.ontadev.libs.message.MessageDispatcher;
import com.ontadev.libs.orm.OrmRepositoryHandler;
import com.ontadev.libs.orm.adapter.EntityRowMapperFactory;
import com.ontadev.libs.orm.database.DatabaseManager;
import com.ontadev.libs.orm.entity.SchemaGenerator;
import com.ontadev.libs.orm.mapper.EntityMapper;
import com.ontadev.libs.player.PlayerResolver;
import lombok.Getter;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;

@SuppressWarnings("unused")
public final class OntaDev_Libs extends OntaDev_Template implements Listener {
    @Getter
    public static OntaDev_Libs instance;

    @Getter
    private static AddonProvider addonProvider;

    private BukkitWorldService worldService;
    private BukkitWorldPoolService worldPools;
    private SchematicService schematicService;
    private PluginInstaller pluginInstaller;

    public static MenuManager defaultMenuManager;
    public static PlayerResolver playerResolver;

    /**
     * Общие (единые для всех плагинов на этой библиотеке) ORM-компоненты.
     * Собираются один раз здесь и прокидываются в IoC каждого плагина
     * в {@link OntaDev_Template#onEnable()}.
     */
    public static DatabaseManager databaseManager;
    public static EntityMapper entityMapper;
    public static SchemaGenerator schemaGenerator;
    public static OrmRepositoryHandler ormRepositoryHandler;

    @Override
    public void onLoad() {
        Message.load(this);
        MessageDispatcher.load(this);

        addonProvider = new AddonProvider(getServer().getServicesManager());

        super.onLoad();
    }

    @Override
    public void onEnable() {
        loadDatabase();

        createDefaultMenuManager();
        registerMenuManager();

        schematicService = new SchematicService();
        worldService = new BukkitWorldService(this);
        worldService.registerLifecycle();
        worldPools = new BukkitWorldPoolService(this, worldService);
        worldService.registerPoolService(worldPools);
        super.onEnable();
        pluginInstaller = PluginInstaller.register(this);
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        try {
            if (pluginInstaller != null) {
                pluginInstaller.close();
            }
            super.onDisable();
        } finally {
            if (schematicService != null) schematicService.close();
            if (worldPools != null) worldPools.close();
            if (worldService != null) worldService.close();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPluginDisable(PluginDisableEvent event) {
        Plugin owner = event.getPlugin();
        if (owner == this || !isEnabled()) {
            return;
        }

        // Bukkit может вызвать событие до onDisable владельца.
        getServer().getScheduler().runTask(this, () -> {
            if (owner.isEnabled()) {
                return;
            }

            ClassLoader ownerLoader = owner.getClass().getClassLoader();
            addonProvider.releaseAddons(owner);
            ormRepositoryHandler.releaseRepositories(ownerLoader);
            schemaGenerator.releaseEntities(ownerLoader);
            entityMapper.releaseEntities(ownerLoader);
            ((MenuManagerImpl) defaultMenuManager).releaseMenus(ownerLoader);
        });
    }

    @Override
    protected void registerAddons(AddonProvider addons) {
        if (worldService != null) {
            addons.registerAddon(() -> worldService, WorldService.class, true);
            addons.registerAddon(() -> worldService, WorldResetService.class, true);
            addons.registerAddon(() -> worldPools, WorldPoolService.class, true);
            addons.registerAddon(() -> schematicService, SchematicService.class, true);
        }
        addons.registerAddon(LuckPerms.class, "LuckPerms", true);
        if (getServer().getPluginManager().isPluginEnabled("ProtocolLib")) {
            addons.registerAddon(ProtocolLibrary::getProtocolManager, ProtocolManager.class, false);
        }
    }

    @Override
    protected int getBStatsId() {
        return 35438;
    }

    @Override
    protected void registerMetrics(PluginMetrics metrics, PluginIoC pluginIoC) {
        metrics.addSimplePie(
                "database_type",
                () -> databaseManager.getDialect().name()
        );
    }

    private void createDefaultMenuManager() {
        IoCContainer container = getPluginIoC().getContainer();
        playerResolver = container.create(PlayerResolver.class);
        defaultMenuManager = container.create(MenuManagerImpl.class);
    }

    private void loadDatabase(){
        PluginIoC ioC = getPluginIoC();

        YamlConfigLoader loader = ioC.get(YamlConfigLoader.class);
        SettingsConfig settingsConfig = loader.loadFromClass(SettingsConfig.class);
        ioC.registerInstance(SettingsConfig.class, settingsConfig); // Регистрация конфига

        String configuredUrl = settingsConfig.getDatabaseSettings().getUrl();
        boolean urlWasMissing = configuredUrl == null || configuredUrl.isBlank();

        DatabaseManager databaseManager = new DatabaseManager(settingsConfig);

        if (urlWasMissing) {
            settingsConfig.save(); // фиксируем в конфиге URL, на который откатились
        }

        EntityMapper entityMapper = new EntityMapper(databaseManager.getDialect());
        SchemaGenerator schemaGenerator = new SchemaGenerator(databaseManager, entityMapper);

        databaseManager.getJdbi().registerRowMapper(new EntityRowMapperFactory(entityMapper));

        OntaDev_Libs.databaseManager = databaseManager;
        OntaDev_Libs.entityMapper = entityMapper;
        OntaDev_Libs.schemaGenerator = schemaGenerator;
        OntaDev_Libs.ormRepositoryHandler = new OrmRepositoryHandler();
    }

    private void registerMenuManager(){
        PluginIoC ioc = getPluginIoC();
        ioc.registerInstance(MenuManager.class, defaultMenuManager);
    }

    @Override
    public void onPluginEnable(PluginIoC pluginIoC) {
        log.info("[OntaDevLibs] Enabled");
    }

}
