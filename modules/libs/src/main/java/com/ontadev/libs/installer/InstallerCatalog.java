package com.ontadev.libs.installer;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginLoadOrder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

final class InstallerCatalog {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]{1,80}");
    private static final Pattern SHA = Pattern.compile("[a-f0-9]{64}");
    private static final int MAX_YAML = 64 * 1024;

    private InstallerCatalog() {
    }

    static List<Entry> read(Path manifest) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        if (!regular(manifest)) {
            return List.of();
        }

        try (InputStream input = Files.newInputStream(manifest)) {
            yaml.loadFromString(new String(readLimited(input, MAX_YAML), java.nio.charset.StandardCharsets.UTF_8));
        }

        ConfigurationSection rows = yaml.getConfigurationSection("plugins");
        if (rows == null) {
            return List.of();
        }

        List<Entry> entries = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (String id : rows.getKeys(false)) {
            ConfigurationSection row = rows.getConfigurationSection(id);
            if (row == null || !row.getBoolean("free") || !row.getBoolean("hot-load")) {
                continue;
            }

            String name = row.getString("plugin-name", "");
            String version = row.getString("version", "");
            String hash = row.getString("sha256", "").toLowerCase(Locale.ROOT);
            String artifact = row.getString("artifact", "");
            int java = row.getInt("java-minimum", 11);
            List<String> minecraft = row.getStringList("minecraft");

            if (!NAME.matcher(name).matches() || version.isBlank() || version.length() > 80
                    || !validHash(hash) || !validArtifact(artifact) || minecraft.isEmpty() || java < 8
                    || !names.add(name.toLowerCase(Locale.ROOT)) || entries.size() >= 128) {
                throw new IOException("Некорректная запись каталога: " + id);
            }

            entries.add(new Entry(name, version, hash, artifact, java, minecraft,
                    row.getString("item.material", "AUTO"), row.getString("item.texture-value", ""),
                    row.getString("item.display-name", "&a<plugin_name>"), row.getStringList("item.lore"),
                    row.getBoolean("remote"), dependencyNames(row, "required-dependencies"),
                    dependencyNames(row, "optional-dependencies"), row.getLong("product-id")));
        }
        return List.copyOf(entries);
    }

    private static List<String> dependencyNames(ConfigurationSection row, String field) throws IOException {
        List<String> names = row.getStringList(field);
        if (names.size() > 64 || names.stream().anyMatch(name -> !NAME.matcher(name).matches())) {
            throw new IOException("Некорректный список зависимостей: " + field);
        }
        return names;
    }

    static boolean validArtifact(String artifact) {
        return NAME.matcher(artifact).matches() && !artifact.startsWith(".") && artifact.endsWith(".jar");
    }

    static boolean validHash(String hash) {
        return SHA.matcher(hash).matches();
    }

    static boolean regular(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }

    static PluginDescriptionFile describe(Path path) throws IOException, InvalidDescriptionException {
        if (!regular(path) || Files.size(path) > InstallerArtifacts.MAX_JAR) {
            throw new IOException("Недоступный или слишком большой JAR");
        }

        try (JarFile jar = new JarFile(path.toFile(), false)) {
            var descriptor = jar.getJarEntry("plugin.yml");
            if (descriptor == null) {
                throw new IOException("В JAR нет plugin.yml");
            }

            try (InputStream input = jar.getInputStream(descriptor)) {
                return new PluginDescriptionFile(new ByteArrayInputStream(readLimited(input, MAX_YAML)));
            }
        }
    }

    static PluginDescriptionFile validate(Entry entry, Path jar) throws IOException, InvalidDescriptionException {
        return validate(entry, jar, true);
    }

    static PluginDescriptionFile validateStagedUpdate(Entry entry, Path jar) throws IOException, InvalidDescriptionException {
        return validate(entry, jar, false);
    }

    private static PluginDescriptionFile validate(Entry entry, Path jar, boolean hot)
            throws IOException, InvalidDescriptionException {
        PluginDescriptionFile description = describe(jar);
        if (!description.getName().equals(entry.name) || !description.getVersion().equals(entry.version)
                || (hot && (description.getLoad() != PluginLoadOrder.POSTWORLD
                || !description.getLibraries().isEmpty()))) {
            throw new IOException("Метаданные JAR не соответствуют записи или требуют запуска с сервером");
        }
        if (entry.remote && (!Set.copyOf(entry.required).equals(Set.copyOf(description.getDepend()))
                || !Set.copyOf(entry.optional).equals(Set.copyOf(description.getSoftDepend())))) {
            throw new IOException("Зависимости скачанного JAR отличаются от каталога");
        }
        try (JarFile archive = new JarFile(jar.toFile(), false)) {
            if (archive.getJarEntry("paper-plugin.yml") != null) {
                throw new IOException("Этот формат плагина пока не поддерживается установщиком");
            }
        }
        if (!entry.sha256.equals(sha256(jar))) {
            throw new IOException("Контрольная сумма JAR не совпадает");
        }
        return description;
    }

    static String sha256(Path path) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }

        try (InputStream input = new DigestInputStream(Files.newInputStream(path), digest)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > InstallerArtifacts.MAX_JAR) {
                    throw new IOException("Превышен размер JAR");
                }
            }
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte value : digest.digest()) {
            hex.append(Character.forDigit((value & 0xFF) >>> 4, 16));
            hex.append(Character.forDigit(value & 0xF, 16));
        }
        return hex.toString();
    }

    private static byte[] readLimited(InputStream input, int limit) throws IOException {
        byte[] bytes = input.readNBytes(limit + 1);
        if (bytes.length > limit) {
            throw new IOException("Превышен размер метаданных");
        }
        return bytes;
    }

    static final class Entry {
        final String name;
        final String version;
        final String sha256;
        final String artifact;
        final int java;
        final List<String> minecraft;
        final String material;
        final String texture;
        final String displayName;
        final List<String> lore;
        final boolean remote;
        final List<String> required;
        final List<String> optional;
        final long productId;

        Entry(String name, String version, String sha256, String artifact, int java, List<String> minecraft,
              String material, String texture, String displayName, List<String> lore, boolean remote,
              List<String> required, List<String> optional, long productId) {
            this.name = name;
            this.version = version;
            this.sha256 = sha256;
            this.artifact = artifact;
            this.java = java;
            this.minecraft = List.copyOf(minecraft);
            this.material = material;
            this.texture = texture;
            this.displayName = displayName;
            this.lore = List.copyOf(lore);
            this.remote = remote;
            this.required = List.copyOf(required);
            this.optional = List.copyOf(optional);
            this.productId = productId;
        }
    }
}
