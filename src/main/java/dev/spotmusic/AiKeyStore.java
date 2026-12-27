package dev.spotmusic;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

final class AiKeyStore {
    private static final int IV_BYTES = 12;
    private static final String MASTER_ENV = "SPOTMUSIC_AI_MASTER_KEY";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Path file;
    private final Path masterFile;
    private final String environmentMaster;
    private Map<String, String> values = Map.of();
    private final Map<String, String> legacyPersonal = new HashMap<>();
    private SecretKeySpec master;

    private AiKeyStore(Path directory, String environmentMaster) {
        file = directory.resolve("ai-keys.yml");
        masterFile = directory.resolve("ai-master.key");
        this.environmentMaster = environmentMaster;
    }

    static AiKeyStore load(Path directory) throws IOException, InvalidConfigurationException {
        return load(directory, System.getenv(MASTER_ENV));
    }

    static AiKeyStore load(Path directory, String environmentMaster) throws IOException, InvalidConfigurationException {
        var store = new AiKeyStore(directory, environmentMaster);
        if (Files.notExists(store.file)) return store;
        var document = new YamlConfiguration();
        document.load(store.file.toFile());
        var loaded = new HashMap<String, String>();
        if (document.contains("format")) {
            if (document.getInt("format") != 1) throw new IOException("Unsupported AI key store format");
            var keys = document.getConfigurationSection("keys");
            if (keys == null) throw new IOException("Missing AI key store entries");
            for (var entry : keys.getValues(true).entrySet()) {
                if (entry.getValue() instanceof org.bukkit.configuration.ConfigurationSection) continue;
                if (!entry.getKey().matches("(?:shared|players\\.[0-9a-f-]{36})\\.(?:openai|gemini)")
                    || !(entry.getValue() instanceof String encoded)) throw new IOException("Invalid AI key store entry");
                if (entry.getKey().startsWith("players.")) store.legacyPersonal.put(entry.getKey(), encoded);
                else loaded.put(entry.getKey(), store.decrypt(entry.getKey(), encoded));
            }
        } else {
            for (AiLyrics.Engine engine : AiLyrics.Engine.values()) {
                String legacy = document.getString(engine.id(), "").strip();
                if (!legacy.isEmpty()) loaded.put(slot(engine), legacy);
            }
            if (!loaded.isEmpty()) store.save(loaded);
        }
        store.values = Map.copyOf(loaded);
        return store;
    }

    String get(AiLyrics.Engine engine) {
        return values.getOrDefault(slot(engine), "");
    }

    void set(AiLyrics.Engine engine, String apiKey) throws IOException {
        String path = slot(engine);
        if (get(engine).equals(apiKey)) return;
        var next = new HashMap<>(values);
        if (apiKey.isEmpty()) next.remove(path);
        else next.put(path, apiKey);
        save(next);
        values = Map.copyOf(next);
    }

    private static String slot(AiLyrics.Engine engine) {
        return "shared." + engine.id();
    }

    private void save(Map<String, String> next) throws IOException {
        var document = new YamlConfiguration();
        document.set("format", 1);
        var keys = document.createSection("keys");
        legacyPersonal.forEach(keys::set);
        for (var entry : next.entrySet()) keys.set(entry.getKey(), encrypt(entry.getKey(), entry.getValue()));
        SpotMusicPlugin.saveYaml(document, file);
    }

    private String encrypt(String path, String value) throws IOException {
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        try {
            byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, master(true), iv, path).doFinal(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array());
        } catch (GeneralSecurityException error) {
            throw new IOException("Could not encrypt the AI key", error);
        }
    }

    private String decrypt(String path, String encoded) throws IOException {
        try {
            var payload = ByteBuffer.wrap(Base64.getDecoder().decode(encoded));
            if (payload.remaining() < IV_BYTES + 16) throw new IOException("Incomplete AI key ciphertext");
            byte[] iv = new byte[IV_BYTES];
            payload.get(iv);
            byte[] ciphertext = new byte[payload.remaining()];
            payload.get(ciphertext);
            return new String(cipher(Cipher.DECRYPT_MODE, master(false), iv, path).doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            throw new IOException("Could not decrypt the AI key", error);
        }
    }

    private static Cipher cipher(int mode, SecretKeySpec key, byte[] iv, String path) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, iv));
        cipher.updateAAD(path.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    private SecretKeySpec master(boolean create) throws IOException {
        if (master != null) return master;
        byte[] key;
        if (environmentMaster != null && !environmentMaster.isBlank()) {
            key = decodeMaster(environmentMaster);
        } else if (!Files.notExists(masterFile)) {
            key = decodeMaster(Files.readString(masterFile));
        } else if (create) {
            key = new byte[32];
            RANDOM.nextBytes(key);
            byte[] encoded = Base64.getEncoder().encode(key);
            if (Files.getFileStore(masterFile.getParent()).supportsFileAttributeView("posix")) {
                try (var output = Files.newByteChannel(masterFile, Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))) {
                    var bytes = ByteBuffer.wrap(encoded);
                    while (bytes.hasRemaining()) output.write(bytes);
                }
            } else Files.write(masterFile, encoded, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } else throw new IOException("AI master key is missing");
        master = new SecretKeySpec(key, "AES");
        return master;
    }

    private static byte[] decodeMaster(String value) throws IOException {
        try {
            byte[] key = Base64.getDecoder().decode(value.strip());
            if (key.length == 32) return key;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("AI master key must be 32 bytes encoded as Base64");
        }
        throw new IOException("AI master key must be 32 bytes encoded as Base64");
    }
}
