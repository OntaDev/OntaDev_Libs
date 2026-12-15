package com.ontadev.libs.installer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

final class InstallerUpdateNotices {
    private static final String FILE = "installer-update-notices.properties";
    private static final int MAX_BYTES = 512 * 1024;
    private static final int MAX_RECORDS = 4096;

    private InstallerUpdateNotices() {
    }

    static Map<String, String> read(Path directory) {
        Path path = directory.resolve(FILE);
        Map<String, String> records = new HashMap<>();
        try {
            if (!InstallerCatalog.regular(path) || Files.size(path) > MAX_BYTES) {
                return records;
            }
            Properties stored = new Properties();
            try (var input = Files.newInputStream(path)) {
                stored.load(input);
            }
            stored.stringPropertyNames().stream().sorted().limit(MAX_RECORDS).forEach(key -> {
                String value = stored.getProperty(key);
                if (key.length() <= 120 && value.length() <= 80) {
                    records.put(key, value);
                }
            });
        } catch (IOException | IllegalArgumentException ignored) {
            // A damaged notice file must not disable the catalog.
        }
        return records;
    }

    static void write(Path directory, Map<String, String> records) throws IOException {
        Properties data = new Properties();
        records.entrySet().stream().sorted(Map.Entry.comparingByKey()).limit(MAX_RECORDS)
                .forEach(entry -> data.setProperty(entry.getKey(), entry.getValue()));
        Path temporary = Files.createTempFile(directory, ".installer-update-notices-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporary)) {
                data.store(output, "OntaDev Libs");
            }
            Files.move(temporary, directory.resolve(FILE), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
