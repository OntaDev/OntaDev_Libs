package com.ontadev.libs.multiverse.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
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
        assertEquals(Map.of("arena", id), storage.findTemporary());
        storage.detachTemporary("arena", id);
        assertFalse(Files.exists(root.resolve("arena")));
        WorldStorage afterRestart = new WorldStorage(root);
        assertEquals(Map.of(".ontadev-delete-" + id, id), afterRestart.findTemporary());
        afterRestart.deleteDetached(id);
        assertTrue(afterRestart.findTemporary().isEmpty());
        assertTrue(Files.exists(root.resolve("old")));
    }

    @Test
    void refusesToClaimOrDeleteAnUnownedDirectory() throws IOException {
        WorldStorage storage = new WorldStorage(root);
        UUID id = UUID.randomUUID();
        Files.createDirectory(root.resolve("foreign"));
        assertThrows(IOException.class, () -> storage.reserve("foreign", id));
        assertThrows(IOException.class, () -> storage.deleteOwned("foreign", id));
        assertTrue(Files.isDirectory(root.resolve("foreign")));
    }

    @Test
    void rejectsPathsOutsideTheWorldContainer() throws IOException {
        WorldStorage storage = new WorldStorage(root);

        assertThrows(IllegalArgumentException.class, () -> storage.resolve("../foreign"));
    }

    @Test
    void deletesOwnedDirectoryOnlyWithMatchingId() throws IOException {
        WorldStorage storage = new WorldStorage(root);
        UUID id = UUID.randomUUID();
        storage.reserve("arena", id);
        Path chunk = Files.writeString(root.resolve("arena/chunk"), "data");
        assertThrows(IOException.class, () -> storage.deleteOwned("arena", UUID.randomUUID()));
        assertTrue(Files.exists(chunk));
        storage.deleteOwned("arena", id);
        assertFalse(Files.exists(root.resolve("arena")));
    }

    @Test
    void refusesToDeleteWorldContainingLinkToExternalFile() throws IOException {
        WorldStorage storage = new WorldStorage(root);
        String worldName = "arena";
        UUID worldId = UUID.randomUUID();
        storage.reserve(worldName, worldId);

        Path worldDirectory = root.resolve(worldName);
        Path externalFile = root.resolve("outside-world.txt");
        Path chunkFile = worldDirectory.resolve("chunk.dat");
        Path linkToExternalFile = worldDirectory.resolve("external-link");
        Files.writeString(externalFile, "external data");
        Files.writeString(chunkFile, "chunk data");
        Files.createSymbolicLink(linkToExternalFile, externalFile);

        assertThrows(IOException.class, () -> storage.deleteOwned(worldName, worldId));

        assertEquals("external data", Files.readString(externalFile));
        assertEquals("chunk data", Files.readString(chunkFile));
        assertEquals(externalFile, Files.readSymbolicLink(linkToExternalFile));
        storage.verifyOwned(worldName, worldId);
    }
}
