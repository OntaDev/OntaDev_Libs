package com.ontadev.libs.installer;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class InstallerRemoteCatalogTest {
    private static final String SHA = "b".repeat(64);

    @Test
    void approvesOnlyAnExplicitlyPinnedAndPublishedDigest() throws Exception {
        assertTrue(InstallerRemoteCatalog.parse(payload(true), Set.of("a".repeat(64))).isEmpty());
        assertTrue(InstallerRemoteCatalog.parse(payload(false), Set.of(SHA)).isEmpty());

        var entries = InstallerRemoteCatalog.parse(payload(true), Set.of(SHA));
        assertEquals(1, entries.size());
        var entry = entries.get(0);
        assertEquals("Fixture", entry.name);
        assertEquals("Fixture.jar", entry.artifact);
        assertEquals("PLAYER_HEAD", entry.material);
        assertEquals(List.of("OntaDev_Libs"), entry.required);
        assertTrue(entry.remote);
    }

    @Test
    void rejectsPathTraversalEvenForAnApprovedDigest() {
        assertThrows(IOException.class, () -> InstallerRemoteCatalog.parse(
                payload(true).replace("Fixture.jar", "../Fixture.jar"), Set.of(SHA)));
    }

    @Test
    void presentationCanUpdateWithoutApprovingNewBytesForInstallation() throws Exception {
        String catalog = payload(true).replace("<plugin_name>", "Новое название");

        assertEquals("Новое название", InstallerRemoteCatalog.parsePresentation(catalog).get(0).displayName);
        assertTrue(InstallerRemoteCatalog.parse(catalog, Set.of("a".repeat(64))).isEmpty());
        assertTrue(InstallerRemoteCatalog.parsePresentation(payload(false)).isEmpty());
    }

    private String payload(boolean enabled) {
        return "[{\"enabled\":" + enabled + ",\"sha256\":\"" + SHA + "\","
                + "\"pluginName\":\"Fixture\",\"version\":\"1.0.0\",\"artifact\":\"Fixture.jar\","
                + "\"javaMinimum\":11,\"minecraft\":[\"1.16.5\"],"
                + "\"requiredDependencies\":[\"OntaDev_Libs\"],\"optionalDependencies\":[],"
                + "\"item\":{\"material\":\"PLAYER_HEAD\",\"displayName\":\"<plugin_name>\",\"lore\":[]}}]";
    }
}
