package com.ontadev.libs.installer;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InstallerWebsiteTest {
    @Test
    void opensOnlyAnOntadevProductOrCatalogAndKeepsTheSource() {
        assertEquals("https://ontadev.site/products/8?utm_source=libs", InstallerWebsite.url("OntaDev_Magnet", 0));
        assertEquals("https://ontadev.site/products/14?utm_source=libs", InstallerWebsite.url("OntaDev_Quests", 15));
        assertEquals("https://ontadev.site/products/17?utm_source=libs", InstallerWebsite.url("Other", 17));
        assertEquals("https://ontadev.site/products?utm_source=libs", InstallerWebsite.url("https://example.com", -1));
        var page = InstallerWebsite.page("OntaDev_Xray", 0, Component.text("Рентген-лампа"));
        var link = page.children().get(page.children().size() - 1);
        assertEquals(ClickEvent.openUrl("https://ontadev.site/products/13?utm_source=libs"), link.clickEvent());
    }
}
