package com.ontadev.libs.installer;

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

class InstallerCatalogTest {
    @TempDir
    Path root;

    @Test
    void validatesExactArtifactAndAutomaticallyReadsDependencies() throws Exception {
        Path jar = descriptor("depend: [OntaDev_Libs]\nsoftdepend: [ProtocolLib]\n", false);
        var descriptor = InstallerCatalog.validate(entry(jar, false, List.of()), jar);
        assertEquals(List.of("OntaDev_Libs"), descriptor.getDepend());
        assertEquals(List.of("ProtocolLib"), descriptor.getSoftDepend());
    }

    @Test
    void rejectsChangingArtifactAfterApproval() throws Exception {
        Path jar = descriptor("", false);
        var entry = entry(jar, false, List.of());
        descriptor("description: altered\n", false);
        assertThrows(IOException.class, () -> InstallerCatalog.validate(entry, jar));
    }

    @Test
    void rejectsStartupAndBootstrapJars() throws Exception {
        Path startup = descriptor("load: STARTUP\n", false);
        assertThrows(IOException.class, () -> InstallerCatalog.validate(entry(startup, false, List.of()), startup));
        Path bootstrap = descriptor("", true);
        assertThrows(IOException.class, () -> InstallerCatalog.validate(entry(bootstrap, false, List.of()), bootstrap));
    }

    @Test
    void rejectsManifestDivergenceAndUnsafeArtifactNames() throws Exception {
        Path jar = descriptor("depend: [OntaDev_Libs]\n", false);
        assertThrows(IOException.class, () -> InstallerCatalog.validate(entry(jar, true, List.of()), jar));
        assertDoesNotThrow(() -> InstallerCatalog.validate(entry(jar, true, List.of("OntaDev_Libs")), jar));
        assertFalse(InstallerCatalog.validArtifact("../Probe.jar"));
        assertFalse(InstallerCatalog.validArtifact("https://example.com/Probe.jar"));
        assertTrue(InstallerCatalog.validArtifact("Probe.jar"));
    }

    private InstallerCatalog.Entry entry(Path jar, boolean remote, List<String> required) throws IOException {
        return new InstallerCatalog.Entry("Probe", "1.0", InstallerCatalog.sha256(jar), "Probe.jar",
                11, List.of("1.16.5"), "BOOK", "", "Probe", List.of(), remote, required, List.of(), 0);
    }

    private Path descriptor(String additional, boolean bootstrap) throws IOException {
        Path jar = root.resolve("Probe.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("plugin.yml"));
            output.write(("name: Probe\nmain: example.Probe\nversion: '1.0'\n" + additional)
                    .getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            if (bootstrap) {
                output.putNextEntry(new JarEntry("paper-plugin.yml"));
                output.closeEntry();
            }
        }
        return jar;
    }
}
