package com.ontadev.libs.installer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import javax.net.ssl.HttpsURLConnection;

final class InstallerArtifacts {
    static final long MAX_JAR = 48L * 1024 * 1024;
    private static final String ARTIFACT_ROOT = "https://ontadev.site/web/api/v1/plugin-installer/artifacts/";

    private InstallerArtifacts() {
    }

    static void fetch(InstallerCatalog.Entry entry, Path offline, Path staged) throws IOException {
        if (!entry.remote) {
            Path jar = offline.resolve(entry.artifact);
            if (!InstallerCatalog.regular(jar) || Files.size(jar) > MAX_JAR) {
                throw new IOException("JAR отсутствует или слишком большой");
            }
            try (InputStream input = Files.newInputStream(jar)) {
                copy(input, staged);
            }
            return;
        }

        if (!InstallerCatalog.validHash(entry.sha256) || !InstallerCatalog.validArtifact(entry.artifact)) {
            throw new IOException("Некорректный адрес артефакта");
        }

        var uri = URI.create(ARTIFACT_ROOT + entry.sha256 + "/" + entry.artifact);
        HttpsURLConnection connection = (HttpsURLConnection) uri.toURL().openConnection(java.net.Proxy.NO_PROXY);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "application/java-archive, application/octet-stream");
        try {
            if (connection.getResponseCode() != 200 || connection.getContentLengthLong() > MAX_JAR) {
                throw new IOException("Сайт не выдал артефакт: HTTP " + connection.getResponseCode());
            }
            try (InputStream input = connection.getInputStream()) {
                copy(input, staged);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void copy(InputStream input, Path staged) throws IOException {
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        byte[] buffer = new byte[8192];
        long total = 0;
        try (OutputStream output = Files.newOutputStream(staged)) {
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_JAR || System.nanoTime() - deadline >= 0 || Thread.currentThread().isInterrupted()) {
                    throw new IOException("Превышено ограничение времени или размера JAR");
                }
                output.write(buffer, 0, read);
            }
        }
    }
}
