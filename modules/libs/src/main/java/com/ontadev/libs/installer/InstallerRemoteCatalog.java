package com.ontadev.libs.installer;

import com.google.gson.Gson;

import javax.net.ssl.HttpsURLConnection;
import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

final class InstallerRemoteCatalog {
    private static final URI CATALOG = URI.create("https://ontadev.site/web/api/v1/plugin-installer/catalog");
    private static final int MAX_BYTES = 192 * 1024;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]{1,80}");
    private static final Pattern MINECRAFT = Pattern.compile("[0-9]{1,2}\\.[0-9]{1,3}(?:\\.[0-9]{1,3})?");

    private InstallerRemoteCatalog() {
    }

    static Catalog fetch(Set<String> trusted, String publicKey) throws IOException {
        boolean signedMode = !publicKey.isBlank();
        if (!signedMode && trusted.isEmpty()) {
            return new Catalog(List.of(), List.of(), 0);
        }

        HttpsURLConnection connection = (HttpsURLConnection) CATALOG.toURL().openConnection(Proxy.NO_PROXY);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "application/json");
        try {
            if (connection.getResponseCode() != 200 || connection.getContentLengthLong() > MAX_BYTES) {
                throw new IOException("Сайт не выдал каталог: HTTP " + connection.getResponseCode());
            }
            try (InputStream input = connection.getInputStream()) {
                var out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (out.size() + count > MAX_BYTES || System.nanoTime() - deadline >= 0
                            || Thread.currentThread().isInterrupted()) {
                        throw new IOException("Превышено ограничение времени или размера каталога");
                    }
                    out.write(buffer, 0, count);
                }
                byte[] raw = out.toByteArray();
                long expires = signedMode ? InstallerCatalogSignature.verify(raw, publicKey,
                        connection.getHeaderField(InstallerCatalogSignature.EXPIRY_HEADER),
                        connection.getHeaderField(InstallerCatalogSignature.SIGNATURE_HEADER)) : 0;
                String json = new String(raw, StandardCharsets.UTF_8);
                List<InstallerCatalog.Entry> approved = parse(json, trusted, signedMode);
                List<InstallerCatalog.Entry> presentation;
                try {
                    presentation = signedMode ? approved : parsePresentation(json);
                } catch (IOException ignored) {
                    presentation = approved;
                }
                return new Catalog(approved, presentation, expires);
            }
        } finally {
            connection.disconnect();
        }
    }

    static List<InstallerCatalog.Entry> parse(String json, Set<String> trusted) throws IOException {
        return parse(json, trusted, false);
    }

    static List<InstallerCatalog.Entry> parsePresentation(String json) throws IOException {
        return parse(json, Set.of(), true);
    }

    private static List<InstallerCatalog.Entry> parse(String json, Set<String> trusted, boolean includeUnpinned) throws IOException {
        RemoteEntry[] records;
        try {
            records = new Gson().fromJson(json, RemoteEntry[].class);
        } catch (RuntimeException e) {
            throw new IOException("Некорректный формат каталога", e);
        }
        if (records == null || records.length > 128) {
            throw new IOException("Некорректный размер каталога");
        }

        List<InstallerCatalog.Entry> entries = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (RemoteEntry row : records) {
            if (row == null || !row.enabled || row.sha256 == null || (!includeUnpinned && !trusted.contains(row.sha256))) {
                continue;
            }

            if (!InstallerCatalog.validHash(row.sha256) || row.artifact == null || !InstallerCatalog.validArtifact(row.artifact)
                    || row.pluginName == null || !NAME.matcher(row.pluginName).matches()
                    || row.version == null || row.version.isBlank() || row.version.length() > 80
                    || row.javaMinimum < 8 || row.javaMinimum > 99
                    || !matches(row.minecraft, MINECRAFT) || row.minecraft.isEmpty()
                    || !matches(row.requiredDependencies, NAME) || !matches(row.optionalDependencies, NAME)
                    || !names.add(row.pluginName.toLowerCase(Locale.ROOT))) {
                throw new IOException("Некорректная запись доверенного релиза");
            }

            RemoteItem item = row.item;
            String material = item == null ? "AUTO" : bounded(item.material, 80, "AUTO");
            String texture = item == null ? "" : bounded(item.textureValue, 4096, "");
            String display = item == null ? "&a<plugin_name>" : bounded(item.displayName, 160, "&a<plugin_name>");
            List<String> lore = item == null || item.lore == null ? List.of()
                    : item.lore.stream().limit(24).map(line -> bounded(line, 240, "")).collect(java.util.stream.Collectors.toList());

            entries.add(new InstallerCatalog.Entry(row.pluginName, row.version, row.sha256, row.artifact,
                    row.javaMinimum, row.minecraft, material, texture, display, lore, true,
                    row.requiredDependencies, row.optionalDependencies, row.productId));
        }
        return List.copyOf(entries);
    }

    private static boolean matches(List<String> strings, Pattern pattern) {
        return strings != null && strings.size() <= 64
                && strings.stream().allMatch(value -> value != null && pattern.matcher(value).matches());
    }

    private static String bounded(String value, int limit, String fallback) {
        return value == null || value.length() > limit ? fallback : value;
    }

    static final class Catalog {
        final List<InstallerCatalog.Entry> entries;
        final List<InstallerCatalog.Entry> presentation;
        final long expires;

        Catalog(List<InstallerCatalog.Entry> entries, List<InstallerCatalog.Entry> presentation, long expires) {
            this.entries = entries;
            this.presentation = presentation;
            this.expires = expires;
        }
    }

    private static final class RemoteEntry {
        long productId;
        String sha256;
        String artifact;
        String pluginName;
        String version;
        int javaMinimum;
        boolean enabled;
        List<String> minecraft;
        List<String> requiredDependencies;
        List<String> optionalDependencies;
        RemoteItem item;
    }

    private static final class RemoteItem {
        String material;
        String textureValue;
        String displayName;
        List<String> lore;
    }
}
