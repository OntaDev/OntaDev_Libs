package com.ontadev.libs.multiverse.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorldStorageTest {
    @TempDir Path root;

    @Test
    void restartScanFindsOnlyExplicitTemporaryMarkersIncludingDetachedWorlds() throws IOException {
        WorldStorage storage = new WorldStorage(root);
        UUID id = UUID.randomUUID();
        storage.reserve("old", UUID.randomUUID());
        storage.reserve("arena", id, true);
        assertEquals(java.util.Map.of("arena", id), storage.findTemporary());
        storage.detachTemporary("arena", id);
        assertFalse(Files.exists(root.resolve("arena")));
        WorldStorage afterRestart = new WorldStorage(root);
        assertEquals(java.util.Map.of(".ontadev-delete-" + id, id), afterRestart.findTemporary());
        afterRestart.deleteDetached(id);
        assertTrue(afterRestart.findTemporary().isEmpty());
        assertTrue(Files.exists(root.resolve("old")));
    }

    @Test
    void refusesExistingDirectoriesAndWrongOwner() throws IOException {
        WorldStorage storage = new WorldStorage(root);
        UUID id = UUID.randomUUID();
        Files.createDirectory(root.resolve("foreign"));
        assertThrows(IOException.class, () -> storage.reserve("foreign", id));
        assertThrows(IOException.class, () -> storage.deleteOwned("foreign", id));
        assertThrows(IllegalArgumentException.class, () -> storage.resolve("../foreign"));

        storage.reserve("arena", id);
        Path chunk = Files.writeString(root.resolve("arena/chunk"), "data");
        assertThrows(IOException.class, () -> storage.deleteOwned("arena", UUID.randomUUID()));
        assertTrue(Files.exists(chunk));
        storage.deleteOwned("arena", id);
        assertFalse(Files.exists(root.resolve("arena")));
    }

    @Test
    void rejectsSymlinksBeforeRemovingAnyFiles() throws IOException {
        WorldStorage storage = new WorldStorage(root);
        UUID id = UUID.randomUUID();
        storage.reserve("arena", id);
        Path external = Files.writeString(root.resolve("external"), "preserve");
        Path chunk = Files.writeString(root.resolve("arena/chunk"), "data");
        Files.createSymbolicLink(root.resolve("arena/link"), external);
        assertThrows(IOException.class, () -> storage.deleteOwned("arena", id));
        assertEquals("preserve", Files.readString(external));
        assertTrue(Files.exists(chunk));
        storage.verifyOwned("arena", id);
    }
}
