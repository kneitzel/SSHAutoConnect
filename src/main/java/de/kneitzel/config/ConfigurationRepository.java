package de.kneitzel.config;

import static java.nio.file.StandardOpenOption.*;

import com.google.gson.*;

import de.kneitzel.model.AppConfig;
import de.kneitzel.model.RdpKeyboardLayout;
import de.kneitzel.model.X11Mode;
import de.neitzel.core.config.ApplicationDirectories;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;

/** Invalid input locks this repository against overwrite for the rest of its lifetime. */
public class ConfigurationRepository {
    /** Location of the versioned JSON document. */
    private final Path file;
    /** Codec for the on-disk configuration format. */
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    /** Protects the existing file against replacement after an unsuccessful load. */
    private boolean blocked;

    /**
     * Creates a repository backed by the given configuration file.
     *
     * @param file JSON file used for loading and atomic replacement
     */
    public ConfigurationRepository(Path file) {
        this.file = file;
    }

    /**
     * Resolves the native application configuration location for this user.
     *
     * @return default path of the configuration document
     */
    public static Path defaultPath() {
        return ApplicationDirectories.configurationDirectory("SSHAutoConnect")
                .resolve("config.json");
    }

    /**
     * Identifies the JSON file managed by this repository.
     *
     * @return configured storage path
     */
    public Path path() {
        return file;
    }

    /**
     * Loads and validates the stored document or supplies defaults for first run.
     *
     * @return validated configuration or first-run defaults
     * @throws IOException if the configuration cannot be read, validated or safely written
     */
    public synchronized AppConfig load() throws IOException {
        if (!Files.exists(file)) return new AppConfig();
        try {
            JsonElement root = JsonParser.parseString(Files.readString(file));
            if (!root.isJsonObject() || !root.getAsJsonObject().has("schemaVersion"))
                throw new IllegalArgumentException("Missing schema version");
            if (!root.getAsJsonObject().get("schemaVersion").isJsonPrimitive()
                    || !root.getAsJsonObject().getAsJsonPrimitive("schemaVersion").isNumber())
                throw new IllegalArgumentException("Schema version must be an integer");
            int version = root.getAsJsonObject().get("schemaVersion").getAsBigDecimal().intValueExact();
            if (version < 1 || version > AppConfig.VERSION)
                throw new IllegalArgumentException("Unsupported configuration version");
            checkStoredIds(root);
            if (version < 4) addLegacyKeyboardLayouts(root.getAsJsonObject());
            AppConfig config = gson.fromJson(root, AppConfig.class);
            if (version == 1) Configurations.validateVersionOneProfiles(config);
            if (version < 3) {
                for (var profile : config.getProfiles()) {
                    if (profile.sshTarget() != null) {
                        profile.sshTarget().setX11Mode(X11Mode.SYSTEM);
                        profile.sshTarget().setAllowPrivateX11(false);
                    }
                }
            }
            config.setSchemaVersion(AppConfig.VERSION);
            Configurations.validate(config);
            return config;
        } catch (IOException | RuntimeException e) {
            blocked = true;
            throw new IOException("Cannot read configuration. Original preserved: " + file, e);
        }
    }

    /**
     * Supplies the legacy default for record components that Gson otherwise reads as null.
     *
     * @param root validated configuration tree from before keyboard layout settings
     */
    private static void addLegacyKeyboardLayouts(JsonObject root) {
        if (!root.has("profiles")) return;
        for (JsonElement value : root.getAsJsonArray("profiles")) {
            JsonObject profile = value.getAsJsonObject();
            if (!profile.has("desktopEndpoints")) continue;
            for (JsonElement desktop : profile.getAsJsonArray("desktopEndpoints")) {
                desktop.getAsJsonObject().addProperty("keyboardLayout", RdpKeyboardLayout.LEGACY.name());
            }
        }
    }

    /**
     * Checks stable identifiers in persisted collections before model defaults are applied.
     *
     * @param element JSON subtree containing persisted identities
     */
    private static void checkStoredIds(JsonElement element) {
        if (!element.isJsonObject()) return;
        JsonObject object = element.getAsJsonObject();
        for (String key :
                java.util.List.of(
                        "profiles", "targets", "desktopEndpoints", "kvmEndpoints", "portMappings", "commands",
                        "assignments", "keyboardRuleSets")) {
            if (!object.has(key)) continue;
            JsonElement children = object.get(key);
            if (!children.isJsonArray())
                throw new IllegalArgumentException("Invalid collection: " + key);
            for (JsonElement child : children.getAsJsonArray()) {
                if (!child.isJsonObject()
                        || !child.getAsJsonObject().has("id")
                        || !child.getAsJsonObject().get("id").isJsonPrimitive())
                    throw new IllegalArgumentException("Missing stable ID in " + key);
                checkStoredIds(child);
            }
        }
    }

    /**
     * Validates the configuration and replaces the previous file through a temporary file.
     *
     * @param config configuration document or target settings to use
     * @throws IOException if the configuration cannot be read, validated or safely written
     */
    public synchronized void save(AppConfig config) throws IOException {
        if (blocked)
            throw new IOException("Configuration is protected after a load failure: " + file);
        Configurations.validate(config);
        Path directory = file.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".ssh-config-", ".tmp");
        try {
            if (Files.getFileStore(temporary).supportsFileAttributeView("posix"))
                Files.setPosixFilePermissions(
                        temporary, PosixFilePermissions.fromString("rw-------"));
            byte[] bytes = gson.toJson(config).getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(temporary, WRITE, TRUNCATE_EXISTING)) {
                java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            replace(temporary, file.toAbsolutePath());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * Moves the completed temporary file into place.
     *
     * @param temporary completed temporary file
     * @param destination final path for the completed file
     * @throws IOException if the configuration cannot be read, validated or safely written
     */
    protected void replace(Path temporary, Path destination) throws IOException {
        Files.move(
                temporary,
                destination,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }
}
