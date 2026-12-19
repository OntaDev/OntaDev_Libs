package com.ontadev.libs.installer;

import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.PluginDescriptionFile;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.Locale;
import java.util.stream.Collectors;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

final class InstallerStagedUpdate {
    private InstallerStagedUpdate() {
    }

    static Installed locate(Path plugins, PluginDescriptionFile running) throws IOException {
        Installed installed = null;
        try (var files = Files.list(plugins)) {
            for (Path jar : files.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .collect(Collectors.toList())) {
                PluginDescriptionFile descriptor;
                try {
                    descriptor = InstallerCatalog.describe(jar);
                } catch (IOException | InvalidDescriptionException ignored) {
                    continue;
                }

                if (!descriptor.getName().equalsIgnoreCase(running.getName())) {
                    continue;
                }
                if (installed != null || !descriptor.getName().equals(running.getName())
                        || !descriptor.getVersion().equals(running.getVersion())
                        || !descriptor.getMain().equals(running.getMain())) {
                    throw new IOException("Не удалось однозначно определить запущенный JAR плагина.");
                }
                installed = new Installed(jar, Files.readAttributes(jar, BasicFileAttributes.class, NOFOLLOW_LINKS));
            }
        }

        if (installed == null) {
            throw new IOException("Запущенный плагин не найден среди JAR в корне папки plugins.");
        }
        return installed;
    }

    static Path folder(Path plugins, Path configuredFolder) throws IOException {
        Path root = plugins.toAbsolutePath().normalize();
        Path update = configuredFolder.toAbsolutePath().normalize();
        if (!root.equals(update.getParent()) || Files.isSymbolicLink(root)) {
            throw new IOException("Папка обновлений должна быть отдельной папкой внутри plugins.");
        }

        try {
            Files.createDirectory(update);
        } catch (FileAlreadyExistsException ignored) {
        }

        if (!Files.isDirectory(update, NOFOLLOW_LINKS)) {
            throw new IOException("Папка обновлений недоступна или является символической ссылкой.");
        }
        return update;
    }

    static boolean alreadyStaged(Path target, InstallerCatalog.Entry entry) throws IOException {
        if (Files.notExists(target, NOFOLLOW_LINKS)) {
            return false;
        }
        if (InstallerCatalog.regular(target) && entry.sha256.equals(InstallerCatalog.sha256(target))) {
            return true;
        }

        throw new IOException("В папке обновлений уже есть другой файл с этим именем.");
    }

    static void publish(Path target, Path candidate, Installed installed) throws IOException {
        BasicFileAttributes current = Files.readAttributes(installed.jar, BasicFileAttributes.class, NOFOLLOW_LINKS);
        if (!current.isRegularFile() || !Objects.equals(current.fileKey(), installed.attributes.fileKey())
                || current.size() != installed.attributes.size()
                || !current.lastModifiedTime().equals(installed.attributes.lastModifiedTime())) {
            throw new IOException("Установленный JAR изменился во время подготовки обновления.");
        }
        if (!Files.isDirectory(target.getParent(), NOFOLLOW_LINKS)) {
            throw new IOException("Папка обновлений изменилась во время загрузки.");
        }

        // Атомарно публикуем проверенный файл, не перезаписывая существующее обновление.
        Files.createLink(target, candidate);
    }

    static final class Installed {
        final Path jar;
        private final BasicFileAttributes attributes;

        Installed(Path jar, BasicFileAttributes attributes) {
            this.jar = jar;
            this.attributes = attributes;
        }
    }
}
