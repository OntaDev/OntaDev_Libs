package com.ontadev.libs.multiverse.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** Хранит маркеры владения каталогами миров. */
public final class WorldStorage {
    private static final String MARKER = ".ontadev-world";
    private static final String TEMPORARY = ".ontadev-temporary";
    private final Path root;

    public WorldStorage(Path root) throws IOException {
        this.root = root.toRealPath();
    }

    public Path resolve(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("Invalid world name: " + name);
        }
        return root.resolve(name);
    }

    public void reserve(String name, UUID id) throws IOException {
        reserve(name, id, false);
    }

    public void reserve(String name, UUID id, boolean temporary) throws IOException {
        Path directory = Files.createDirectory(resolve(name));
        Path marker = directory.resolve(MARKER);
        try {
            Files.writeString(marker, id.toString(), CREATE_NEW);
            if (temporary) Files.createFile(directory.resolve(TEMPORARY));
        } catch (IOException failure) {
            try {
                Files.deleteIfExists(marker);
                Files.delete(directory);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public void verifyOwned(String name, UUID id) throws IOException {
        verifyDirectory(resolve(name), id);
    }

    private void verifyDirectory(Path directory, UUID id) throws IOException {
        Path marker = directory.resolve(MARKER);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
                || Files.size(marker) != 36 || !id.toString().equals(Files.readString(marker))) {
            throw new IOException("World directory is not owned by this instance: " + directory);
        }
    }

    public void deleteOwned(String name, UUID id) throws IOException {
        deleteDirectory(resolve(name), id);
    }

    /** Переименовывает каталог выгруженного мира перед фоновым удалением. */
    public void detachTemporary(String name, UUID id) throws IOException {
        Path directory = resolve(name);
        verifyDirectory(directory, id);
        if (!isTemporary(directory)) throw new IOException("Missing temporary world marker: " + name);
        Files.move(directory, detachedPath(id), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    public void deleteDetached(UUID id) throws IOException {
        Path directory = detachedPath(id);
        if (!isTemporary(directory)) throw new IOException("Missing temporary world marker: " + directory);
        deleteDirectory(directory, id);
    }

    private Path detachedPath(UUID id) {
        return root.resolve(".ontadev-delete-" + id);
    }

    private boolean isTemporary(Path directory) {
        return Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(directory.resolve(TEMPORARY), LinkOption.NOFOLLOW_LINKS);
    }

    /** Находит временные каталоги с маркером владения, включая ожидающие удаления. */
    public Map<String, UUID> findTemporary() throws IOException {
        Map<String, UUID> result = new LinkedHashMap<>();
        try (java.nio.file.DirectoryStream<Path> paths = Files.newDirectoryStream(root)) {
            for (Path directory : paths) {
                if (!isTemporary(directory)) continue;
                String name = directory.getFileName().toString();
                try {
                    Path marker = directory.resolve(MARKER);
                    if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || Files.size(marker) != 36) continue;
                    UUID id = UUID.fromString(Files.readString(marker));
                    if (name.matches("[A-Za-z0-9_-]{1,64}") || directory.equals(detachedPath(id))) {
                        verifyDirectory(directory, id);
                        result.put(name, id);
                    }
                } catch (IOException | IllegalArgumentException ignored) {
                }
            }
        }
        return result;
    }

    private void deleteDirectory(Path directory, UUID id) throws IOException {
        verifyDirectory(directory, id);
        Path temporary = directory.resolve(TEMPORARY);
        boolean wasTemporary = isTemporary(directory);
        Path marker = directory.resolve(MARKER);
        List<Path> paths;
        try (Stream<Path> files = Files.walk(directory)) {
            paths = files.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
        }
        for (Path path : paths) {
            if (Files.isSymbolicLink(path)) throw new IOException("Symbolic link in world directory: " + path);
        }
        for (Path path : paths) {
            if (!path.equals(marker) && !path.equals(temporary) && !path.equals(directory)) Files.delete(path);
        }
        Files.deleteIfExists(temporary);
        Files.delete(marker);
        try {
            Files.delete(directory);
        } catch (IOException failure) {
            try {
                Files.writeString(marker, id.toString(), CREATE_NEW);
                if (wasTemporary) Files.createFile(temporary);
            } catch (IOException restore) {
                failure.addSuppressed(restore);
            }
            throw failure;
        }
    }
}
