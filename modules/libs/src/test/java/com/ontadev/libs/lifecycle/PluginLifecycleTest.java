package com.ontadev.libs.lifecycle;

import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class PluginLifecycleTest {
    private final Server server = mock(Server.class);
    private final PluginManager manager = mock(PluginManager.class);
    private final JavaPlugin owner = mock(JavaPlugin.class, withSettings().extraInterfaces(RestartablePlugin.class));
    private final PluginLifecycle lifecycle = new PluginLifecycle(owner);

    @BeforeEach
    void setUp() {
        when(server.isPrimaryThread()).thenReturn(true);
        when(server.getPluginManager()).thenReturn(manager);
        when(owner.getServer()).thenReturn(server);
        when(owner.getLogger()).thenReturn(Logger.getLogger("managed-lifecycle-test"));
    }

    @Test
    void reloadInvokesOnlyTheExactPluginContract() throws Exception {
        Plugin plugin = fixture("KitTest", "provides: [KitAlias]\n", true, ReloadablePlugin.class);
        when(manager.getPlugins()).thenReturn(new Plugin[]{plugin});

        assertTrue(lifecycle.canReload(plugin));
        assertTrue(lifecycle.reload("kittest").contains("перечитаны"));
        assertTrue(lifecycle.reload("KitAlias").contains("точное имя"));
        verify((ReloadablePlugin) plugin, times(1)).reloadPlugin();
        verify(manager, never()).disablePlugin(plugin);
        verify(manager, never()).enablePlugin(plugin);
    }

    @Test
    void noSupportOrDisabledMeansNoCallback() throws Exception {
        Plugin ordinary = fixture("Ordinary", "", true);
        Plugin disabled = fixture("Disabled", "", false, ReloadablePlugin.class, RestartablePlugin.class);
        when(manager.getPlugins()).thenReturn(new Plugin[]{ordinary, disabled});

        assertFalse(lifecycle.canReload(ordinary));
        assertFalse(lifecycle.canRestart(ordinary));
        assertFalse(lifecycle.canReload(disabled));
        assertTrue(lifecycle.reload("Ordinary").contains("не поддерживает"));
        assertTrue(lifecycle.restart("Ordinary").contains("не поддерживает"));
        assertTrue(lifecycle.restart("Disabled").contains("выключен"));
        verify((ReloadablePlugin) disabled, never()).reloadPlugin();
        verify((RestartablePlugin) disabled, never()).restartPlugin();
    }

    @Test
    void restartNeverUsesBukkitDisableAndRejectsEnabledDependentsAndTheOwner() throws Exception {
        Plugin plugin = fixture("KitTest", "provides: [KitAlias]\n", true, RestartablePlugin.class);
        Plugin dependent = fixture("Dependent", "depend: [KitAlias]\n", true);
        Plugin optional = fixture("Optional", "softdepend: [KitTest]\n", true);
        when(owner.getName()).thenReturn("OntaDev_Libs");
        when(owner.getDescription()).thenReturn(new PluginDescriptionFile("OntaDev_Libs", "1", "probe.Libs"));
        when(owner.isEnabled()).thenReturn(true);
        when(manager.getPlugins()).thenReturn(new Plugin[]{owner, plugin, dependent, optional});

        assertFalse(lifecycle.canRestart(plugin));
        assertTrue(lifecycle.restart("KitTest").contains("Dependent, Optional"));
        assertTrue(lifecycle.restart("OntaDev_Libs").contains("вместе с сервером"));
        verify((RestartablePlugin) plugin, never()).restartPlugin();
        verify((RestartablePlugin) owner, never()).restartPlugin();

        when(manager.getPlugins()).thenReturn(new Plugin[]{plugin, dependent, optional});
        when(dependent.isEnabled()).thenReturn(false);
        when(optional.isEnabled()).thenReturn(false);
        assertTrue(lifecycle.canRestart(plugin));
        assertTrue(lifecycle.restart("KitTest").contains("без выгрузки"));
        verify((RestartablePlugin) plugin, times(1)).restartPlugin();
        verify(manager, never()).disablePlugin(plugin);
        verify(manager, never()).enablePlugin(plugin);
    }

    @Test
    void reportsFailureAndClearsReentrancyGuard() throws Exception {
        Plugin plugin = fixture("KitTest", "", true, ReloadablePlugin.class);
        when(manager.getPlugins()).thenReturn(new Plugin[]{plugin});
        ReloadablePlugin reloadable = (ReloadablePlugin) plugin;

        doThrow(new IllegalArgumentException("Invalid fixture config")).doAnswer(call -> {
            assertTrue(lifecycle.reload("KitTest").contains("уже выполняется"));
            return null;
        }).when(reloadable).reloadPlugin();

        assertTrue(lifecycle.reload("KitTest").contains("Не удалось"));
        assertTrue(lifecycle.reload("KitTest").contains("перечитаны"));
        verify(reloadable, times(2)).reloadPlugin();
    }

    @Test
    void offMainThreadIsRejectedBeforeTargetLookup() {
        when(server.isPrimaryThread()).thenReturn(false);

        assertTrue(lifecycle.reload("KitTest").contains("основном потоке"));
        assertTrue(lifecycle.restart("KitTest").contains("основном потоке"));
        verifyNoInteractions(manager);
    }

    @Test
    void rejectsDuplicateExactNamesInsteadOfChoosingAnInstance() throws Exception {
        Plugin first = fixture("KitTest", "", true, RestartablePlugin.class);
        Plugin second = fixture("KitTest", "", true, RestartablePlugin.class);
        when(manager.getPlugins()).thenReturn(new Plugin[]{first, second});

        assertTrue(lifecycle.restart("KitTest").contains("точное имя"));
        verify((RestartablePlugin) first, never()).restartPlugin();
        verify((RestartablePlugin) second, never()).restartPlugin();
    }

    private Plugin fixture(String name, String extra, boolean enabled, Class<?>... contracts) throws Exception {
        Plugin plugin = contracts.length == 0 ? mock(Plugin.class) : mock(Plugin.class, withSettings().extraInterfaces(contracts));
        when(plugin.getName()).thenReturn(name);
        when(plugin.isEnabled()).thenReturn(enabled);
        when(plugin.getDescription()).thenReturn(new PluginDescriptionFile(new StringReader(
                "name: " + name + "\nmain: probe." + name + "\nversion: '1'\n" + extra)));
        return plugin;
    }
}
