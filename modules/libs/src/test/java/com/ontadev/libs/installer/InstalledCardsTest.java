package com.ontadev.libs.installer;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InstalledCardsTest {
    @Test
    void showsOwnPluginsWithoutConsultingMarketAndLeavesDependenciesInOriginalIndex() {
        var pro = new PluginDescriptionFile("OntaDev_Sanity", "1.0", "com.ontadev.sanity.SanityPlugin");
        var hidden = new PluginDescriptionFile("OntaDev_Xray", "1.0", "com.ontadev.xray.Xray");
        var old = new PluginDescriptionFile("PPFSS_OreRay", "1.0", "com.ppfss.oreray.OreRay");
        var worldEdit = new PluginDescriptionFile("WorldEdit", "1.0", "com.sk89q.worldedit.bukkit.WorldEditPlugin");
        var pretender = new PluginDescriptionFile("OntaDev_Unrelated", "1.0", "org.example.Unrelated");
        var installed = new LinkedHashMap<String, PluginDescriptionFile>();
        installed.put("ontadev_sanity", pro);
        installed.put("legacy_alias", pro);
        installed.put("worldedit", worldEdit);
        installed.put("ontadev_xray", hidden);
        installed.put("ppfss_oreray", old);
        installed.put("ontadev_unrelated", pretender);
        assertEquals(List.of(pro, hidden, old), PluginInstaller.installedCards(installed));
        assertEquals(worldEdit, installed.get("worldedit"));
    }
}
