package dev.spotmusic;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

final class CompanionRegistrations {
    private final Path file;
    private Map<String, UUID> entries = new HashMap<>();

    CompanionRegistrations(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) return;
        var properties = new Properties();
        try (var input = Files.newInputStream(file)) {
            properties.load(input);
            for (String digest : properties.stringPropertyNames()) {
                if (!digest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid registration digest");
                entries.put(digest, UUID.fromString(properties.getProperty(digest)));
            }
        } catch (IllegalArgumentException error) {
            throw new IOException("Invalid companion registrations file", error);
        }
    }

    synchronized boolean add(String credential, UUID player) throws IOException {
        if (entries.values().stream().filter(player::equals).count() >= 32) return false;
        var updated = new HashMap<>(entries);
        updated.put(digest(credential), player);
        save(updated);
        return true;
    }

    synchronized UUID find(String credential) {
        return credential != null && credential.matches("[A-Za-z0-9_-]{43}")
            ? entries.get(digest(credential)) : null;
    }

    synchronized void revoke(UUID player) throws IOException {
        var updated = new HashMap<>(entries);
        if (updated.values().removeIf(player::equals)) save(updated);
    }

    private void save(Map<String, UUID> updated) throws IOException {
        var properties = new Properties();
        updated.forEach((digest, player) -> properties.setProperty(digest, player.toString()));
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "companion-registrations-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporary)) {
                properties.store(output, "SpotMusic companion registrations");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            entries = updated;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String digest(String credential) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(credential.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
