package com.ontadev.libs.installer;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class InstallerStagedUpdateTest {
    @TempDir
    Path root;

    @Test
    void publishesNewVersionUnderExactInstalledFileNameWithoutChangingRunningJar() throws Exception {
        Path plugins = Files.createDirectory(root.resolve("plugins"));
        Path running = jar(plugins.resolve("renamed.jar"), "1.0", "STARTUP");
        Path update = InstallerStagedUpdate.folder(plugins, plugins.resolve("pending-on-restart"));
        Path candidate = jar(update.resolve("download.part"), "2.0", "STARTUP");
        var installed = InstallerStagedUpdate.locate(plugins, InstallerCatalog.describe(running));
        var release = release(candidate);

        assertEquals("2.0", InstallerCatalog.validateStagedUpdate(release, candidate).getVersion());
        assertThrows(IOException.class, () -> InstallerCatalog.validate(release, candidate));
        Path target = update.resolve(installed.jar.getFileName());
        assertFalse(InstallerStagedUpdate.alreadyStaged(target, release));
        InstallerStagedUpdate.publish(target, candidate, installed);
        Files.delete(candidate);

        assertTrue(InstallerStagedUpdate.alreadyStaged(target, release));
        assertEquals("2.0", InstallerCatalog.describe(target).getVersion());
        assertEquals("1.0", InstallerCatalog.describe(running).getVersion());
    }

    @Test
    void refusesClobberingOtherStagedFileAndRejectsChangedInstalledJar() throws Exception {
        Path plugins = Files.createDirectory(root.resolve("plugins"));
        Path running = jar(plugins.resolve("plugin.jar"), "1.0", "POSTWORLD");
        Path update = InstallerStagedUpdate.folder(plugins, plugins.resolve("update"));
        Path candidate = jar(update.resolve("download.part"), "2.0", "POSTWORLD");
        Path target = jar(update.resolve("plugin.jar"), "1.5", "POSTWORLD");
        var installed = InstallerStagedUpdate.locate(plugins, InstallerCatalog.describe(running));

        assertThrows(IOException.class, () -> InstallerStagedUpdate.alreadyStaged(target, release(candidate)));
        assertThrows(IOException.class, () -> InstallerStagedUpdate.publish(target, candidate, installed));
        assertEquals("1.5", InstallerCatalog.describe(target).getVersion());

        Files.delete(target);
        Files.writeString(running, "external change");
        assertThrows(IOException.class, () -> InstallerStagedUpdate.publish(target, candidate, installed));
        assertFalse(Files.exists(target));
    }

    @Test
    void refusesAmbiguousInstalledJarsAndInvalidUpdateFolders() throws Exception {
        Path plugins = Files.createDirectory(root.resolve("plugins"));
        Path first = jar(plugins.resolve("one.jar"), "1.0", "POSTWORLD");
        jar(plugins.resolve("two.jar"), "1.0", "POSTWORLD");
        PluginDescriptionFile running = InstallerCatalog.describe(first);

        assertThrows(IOException.class, () -> InstallerStagedUpdate.locate(plugins, running));
        assertThrows(IOException.class, () -> InstallerStagedUpdate.folder(plugins, plugins));
        assertThrows(IOException.class, () -> InstallerStagedUpdate.folder(plugins, root.resolve("outside")));
        Path elsewhere = Files.createDirectory(root.resolve("other"));
        Files.createSymbolicLink(plugins.resolve("update"), elsewhere);
        assertThrows(IOException.class, () -> InstallerStagedUpdate.folder(plugins, plugins.resolve("update")));
    }

    @Test
    void verifiesSignedCatalogMetadataAgainstDownloadedJar() throws Exception {
        Path candidate = jar(root.resolve("download.part"), "2.0", "POSTWORLD");
        var expected = new InstallerCatalog.Entry("OntaDev_Test", "2.0", "0".repeat(64), "plugin.jar",
                11, List.of("1.16.5"), "AUTO", "", "", List.of(), true, List.of(), List.of(), 0);

        assertThrows(IOException.class, () -> InstallerCatalog.validateStagedUpdate(expected, candidate));
    }

    private static Path jar(Path path, String version, String load) throws IOException {
        try (var jar = new JarOutputStream(Files.newOutputStream(path))) {
            jar.putNextEntry(new JarEntry("plugin.yml"));
            jar.write(("name: OntaDev_Test\nversion: '" + version + "'\nmain: com.ontadev.Test\nload: " + load + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return path;
    }

    private static InstallerCatalog.Entry release(Path path) throws IOException {
        return new InstallerCatalog.Entry("OntaDev_Test", "2.0", InstallerCatalog.sha256(path), "plugin.jar",
                11, List.of("1.16.5"), "AUTO", "", "", List.of(), true, List.of(), List.of(), 0);
    }
}
