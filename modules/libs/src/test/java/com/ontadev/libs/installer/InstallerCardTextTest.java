package com.ontadev.libs.installer;

import com.ontadev.libs.message.Message;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InstallerCardTextTest {
    @Test
    void knownCardsHaveAConcreteDescriptionAndUnknownPluginsKeepTheirName() {
        var shulkers = InstallerCardText.style("OntaDev_Shulkers", Material.BOOK);
        var other = InstallerCardText.style("ThirdParty", Material.PAPER);
        assertEquals(Material.SHULKER_BOX, shulkers.icon);
        assertTrue(shulkers.description.get(0).contains("из инвентаря"));
        assertEquals("ThirdParty", new Message(other.title).getFirstStringParsed());
        assertTrue(other.description.isEmpty());
        assertEquals(Material.PAPER, other.icon);
    }

    @Test
    void separatorUsesOneNativeStrikeInsteadOfJointedGlyphs() {
        var separator = new Message(InstallerCardText.DIVIDER).getFirstComponentParsed();
        assertEquals("                ", new Message(InstallerCardText.DIVIDER).getFirstStringParsed());
        assertEquals(1, separator.children().size());
        assertEquals(TextDecoration.State.TRUE, separator.children().get(0).decoration(TextDecoration.STRIKETHROUGH));
    }
}
