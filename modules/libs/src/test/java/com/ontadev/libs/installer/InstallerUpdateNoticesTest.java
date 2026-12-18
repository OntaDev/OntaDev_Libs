package com.ontadev.libs.installer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstallerUpdateNoticesTest {
    @TempDir
    Path directory;

    @Test
    void persistsTheLastNoticeForEachAdminAndPlugin() throws Exception {
        var notices = Map.of("user.ontadev_xray", "1.0.1", "other.ontadev_magnet", "0.0.3");
        InstallerUpdateNotices.write(directory, notices);
        assertEquals(notices, InstallerUpdateNotices.read(directory));

        var next = Map.of("user.ontadev_xray", "1.0.2");
        InstallerUpdateNotices.write(directory, next);
        assertEquals(next, InstallerUpdateNotices.read(directory));
    }

    @Test
    void brokenFileDoesNotPreventUsingTheInstaller() throws Exception {
        Files.writeString(directory.resolve("installer-update-notices.properties"), "x=\\uNOPE");
        assertTrue(InstallerUpdateNotices.read(directory).isEmpty());
    }
}
