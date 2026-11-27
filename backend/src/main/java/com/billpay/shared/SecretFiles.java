package com.billpay.shared;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads secret files (keys) that live outside Git, in infra/secrets/ locally. A relative path is
 * tried from the current folder, then from its parent: the app starts from the repo root or from
 * backend/ (IntelliJ, mvn -pl backend), and paths in .env are relative to the repo root.
 */
public final class SecretFiles {

    private SecretFiles() {
    }

    public static Path resolve(String file) {
        Path path = Path.of(file);
        if (path.isAbsolute() || Files.exists(path)) {
            return path;
        }
        Path fromParent = Path.of("..").resolve(path).normalize();
        if (Files.exists(fromParent)) {
            return fromParent;
        }
        throw new IllegalStateException("Secret file not found: " + file);
    }

    public static String read(String file) {
        try {
            return Files.readString(resolve(file)).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }
}
