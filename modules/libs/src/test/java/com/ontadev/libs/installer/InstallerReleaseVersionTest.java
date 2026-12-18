package com.ontadev.libs.installer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstallerReleaseVersionTest {
    @Test
    void comparesNumbersAndIgnoresBuildMetadata() {
        assertTrue(InstallerReleaseVersion.isNewer("v1.9", "1.10.0+build.4"));
        assertTrue(InstallerReleaseVersion.isNewer("1.2", "V1.2.1"));
        assertFalse(InstallerReleaseVersion.isNewer("v1.10", "1.10.0+ci.32"));
        assertFalse(InstallerReleaseVersion.isNewer("1.10", "1.9.4"));
    }

    @Test
    void comparesSemverPrereleasesAndDoesNotMixEditions() {
        assertTrue(InstallerReleaseVersion.isNewer("1.0.0-rc.9", "1.0.0-rc.10"));
        assertTrue(InstallerReleaseVersion.isNewer("1.0.0-alpha.1", "1.0.0-alpha.beta"));
        assertTrue(InstallerReleaseVersion.isNewer("1.0.0-beta.2-free", "1.0.0-Free"));
        assertTrue(InstallerReleaseVersion.isNewer("1.0.0-free-beta.2", "1.0.0-free-rc.1"));
        assertTrue(InstallerReleaseVersion.isNewer("1.0.0-free", "1.1.0-free"));
        assertFalse(InstallerReleaseVersion.isNewer("1.0.0", "1.0.0-rc.1"));
        assertFalse(InstallerReleaseVersion.isNewer("1.0.0-free", "2.0.0-pro"));
        assertFalse(InstallerReleaseVersion.isNewer("1.0.0", "2.0.0-free"));
        assertFalse(InstallerReleaseVersion.isNewer("1.0.0-pro", "2.0.0"));
    }

    @Test
    void rejectsUnrecognizedOrAmbiguousVersions() {
        assertFalse(InstallerReleaseVersion.isNewer("1.2.3", "latest"));
        assertFalse(InstallerReleaseVersion.isNewer(null, "2.0"));
        assertFalse(InstallerReleaseVersion.isNewer("1.2.3", "2.0.0.1"));
        assertFalse(InstallerReleaseVersion.isNewer("1.2.3", "2.0.0-rc.01"));
        assertFalse(InstallerReleaseVersion.isNewer("1.0.0-free", "2.0.0-free-pro"));
    }
}
