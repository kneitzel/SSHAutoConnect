package de.kneitzel;

import static org.junit.jupiter.api.Assertions.*;

import de.kneitzel.config.*;
import de.kneitzel.model.*;
import javafx.scene.input.KeyCode;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;

/** Tests versioned persistence, validation and migration with isolated files. */
class RepositoryTest {

    /** Creates the RepositoryTest fixture. */
    RepositoryTest() {}

    /** Temporary root for configuration files and migration sources. */
    @TempDir Path temp;

    /**
     * Builds a valid profile and target configuration for round-trip tests.
     *
     * @return valid configuration containing a test profile
     */
    static AppConfig config() {
        AppConfig c = new AppConfig();
        Profile p = new Profile();
        p.setName("Office");
        SshConfig t = new SshConfig();
        t.setHostname("example.test");
        t.setUsername("user");
        p.getTargets().add(t);
        c.getProfiles().add(p);
        return c;
    }

    /**
     * Checks file preferences, omitted settings and validation without inspecting user files.
     * @throws Exception on persistence failure
     */
    @Test void filePreferences() throws Exception {
        var config = config();
        var repository = new ConfigurationRepository(temp.resolve("files.json"));
        var json = new com.google.gson.Gson().toJsonTree(config).getAsJsonObject();
        json.remove("maxTransfers");
        json.remove("fileRoots");
        Files.writeString(repository.path(), json.toString());
        var loaded = repository.load();
        assertEquals(3, loaded.getMaxTransfers());
        assertEquals(config.getFileRoots(), loaded.getFileRoots());
        loaded.setMaxTransfers(7);
        loaded.setFileRoots(java.util.List.of("Home", temp.toString(), "Computer"));
        repository.save(loaded);
        assertEquals(7, repository.load().getMaxTransfers());
        assertEquals(loaded.getFileRoots(), repository.load().getFileRoots());
        loaded.setMaxTransfers(17);
        assertThrows(IllegalArgumentException.class, () -> Configurations.validate(loaded));
        loaded.setMaxTransfers(3);
        loaded.setFileRoots(java.util.List.of("relative"));
        assertThrows(IllegalArgumentException.class, () -> Configurations.validate(loaded));
    }

    /**
     * Upgrades version 1 in memory before the next save, preserving all old identities and settings.
     *
     * @throws Exception if the fixture cannot be read or saved
     */
    @Test
    void migratesVersionOneOnlyOnSave() throws Exception {
        var source = config();
        var profile = source.getProfiles().getFirst();
        var target = profile.sshTarget();
        target.setX11Mode(X11Mode.SYSTEM);
        target.setAutoConnect(true);
        target.setSaveCredentials(true);
        target.setEncryptedCredentials(new SecretEnvelope(1, "key", "nonce", "ciphertext"));
        var mapping = new PortMapping();
        target.getPortMappings().add(mapping);
        var command = new NamedCommand();
        command.setName("Start service");
        command.setCommand("start");
        target.getCommands().add(command);
        var assignment = new CommandAssignment(command.getId(), CommandEvent.BEFORE_FORWARDING_START);
        mapping.getAssignments().add(assignment);
        var gson = new com.google.gson.Gson();
        var v1 = gson.toJsonTree(source).getAsJsonObject();
        v1.addProperty("schemaVersion", 1);
        v1.remove("keyboardSource");
        var storedProfile = v1.getAsJsonArray("profiles").get(0).getAsJsonObject();
        storedProfile.remove("desktopEndpoints");
        storedProfile.remove("kvmEndpoints");
        var storedTarget = storedProfile.getAsJsonArray("targets").get(0).getAsJsonObject();
        storedTarget.remove("x11Display");
        storedTarget.remove("xauthPath");
        storedTarget.remove("trustedX11");
        storedTarget.remove("x11Mode");
        storedTarget.remove("x11KeyboardLayout");
        Path file = temp.resolve("config.json");
        Files.writeString(file, v1.toString());

        var repository = new ConfigurationRepository(file);
        var loaded = repository.load();
        assertEquals(AppConfig.VERSION, loaded.getSchemaVersion());
        assertEquals(v1.toString(), Files.readString(file));
        assertEquals(gson.toJsonTree(source), gson.toJsonTree(loaded));
        repository.save(loaded);
        assertEquals(gson.toJsonTree(source), gson.toJsonTree(repository.load()));
        assertTrue(Files.readString(file).contains("\"schemaVersion\": " + AppConfig.VERSION));
    }

    /** Preserves the external system policy and options when upgrading a v2 document. */
    @Test
    void migratesVersionTwoX11AndRejectsUnknownModes() throws Exception {
        var settings = config();
        var target = settings.getProfiles().getFirst().sshTarget();
        target.setX11Display(":17");
        target.setXauthPath("/fixture/xauth");
        target.setTrustedX11(true);
        var gson = new com.google.gson.Gson();
        var root = gson.toJsonTree(settings).getAsJsonObject();
        root.addProperty("schemaVersion", 2);
        root.remove("keyboardSource");
        var stored = root.getAsJsonArray("profiles").get(0).getAsJsonObject()
                .getAsJsonArray("targets").get(0).getAsJsonObject();
        stored.remove("x11Mode");
        stored.remove("allowPrivateX11");
        stored.remove("rootlessX11");
        stored.remove("x11KeyboardLayout");
        var file = temp.resolve("x11.json");
        Files.writeString(file, gson.toJson(root));
        var repository = new ConfigurationRepository(file);
        var upgraded = repository.load();
        var migrated = upgraded.getProfiles().getFirst().sshTarget();
        assertEquals(X11Mode.SYSTEM, migrated.getX11Mode());
        assertEquals(":17", migrated.getX11Display());
        assertEquals("/fixture/xauth", migrated.getXauthPath());
        assertTrue(migrated.isTrustedX11());
        assertFalse(migrated.isAllowPrivateX11());
        assertFalse(migrated.isRootlessX11());
        migrated.setX11Mode(X11Mode.AUTOMATIC);
        migrated.setAllowPrivateX11(true);
        migrated.setRootlessX11(true);
        repository.save(upgraded);
        var reloaded = new ConfigurationRepository(file).load().getProfiles().getFirst().sshTarget();
        assertEquals(X11Mode.AUTOMATIC, reloaded.getX11Mode());
        assertTrue(reloaded.isAllowPrivateX11());
        assertTrue(reloaded.isRootlessX11());
        Files.writeString(file, Files.readString(file).replace("AUTOMATIC", "UNKNOWN_DISPLAY"));
        var recovery = new ConfigurationRepository(file);
        assertThrows(IOException.class, recovery::load);
        assertThrows(IOException.class, () -> recovery.save(upgraded));
    }

    /**
     * A new profile defaults to WeirdX first while explicit saved modes keep their old semantics.
     * @throws IOException if the configuration cannot be saved or reloaded
     */
    @Test
    void defaultsToWeirdXFirstUnlessAnExistingBackendWasSaved() throws IOException {
        var settings = config();
        var target = settings.getProfiles().getFirst().sshTarget();
        assertEquals(X11Mode.WEIRDX_FIRST, target.getX11Mode());
        assertEquals(X11ForwardingMode.DISABLED, target.getX11Forwarding());
        var repository = new ConfigurationRepository(temp.resolve("display-modes.json"));
        for (var mode : X11Mode.values()) {
            target.setX11Mode(mode);
            repository.save(settings);
            assertEquals(mode, repository.load().getProfiles().getFirst().sshTarget().getX11Mode());
        }
    }

    /**
     * Loads old profile data with connection forwarding disabled, then round-trips both trust choices.
     * @throws IOException if the fixture cannot be read or saved
     */
    @Test
    void connectionX11PolicyIsAdditiveAndIndependentOfTheSeparateTerminal() throws IOException {
        var settings = config();
        var target = settings.getProfiles().getFirst().sshTarget();
        target.setX11Mode(X11Mode.PRIVATE_UNTRUSTED);
        target.setTrustedX11(true);
        var gson = new com.google.gson.Gson();
        var root = gson.toJsonTree(settings).getAsJsonObject();
        root.getAsJsonArray("profiles").get(0).getAsJsonObject().getAsJsonArray("targets")
                .get(0).getAsJsonObject().remove("x11Forwarding");
        var file = temp.resolve("connection-x11.json");
        Files.writeString(file, gson.toJson(root));
        var repository = new ConfigurationRepository(file);
        var loaded = repository.load();
        var migrated = loaded.getProfiles().getFirst().sshTarget();
        assertEquals(X11ForwardingMode.DISABLED, migrated.getX11Forwarding());
        assertEquals(X11Mode.PRIVATE_UNTRUSTED, migrated.getX11Mode());
        assertTrue(migrated.isTrustedX11());
        for (var mode : X11ForwardingMode.values()) {
            migrated.setX11Forwarding(mode);
            repository.save(loaded);
            var reloaded = repository.load().getProfiles().getFirst().sshTarget();
            assertEquals(mode, reloaded.getX11Forwarding());
            assertEquals(X11Mode.PRIVATE_UNTRUSTED, reloaded.getX11Mode());
            assertTrue(reloaded.isTrustedX11());
        }
    }

    /**
     * Upgrades v3 endpoints and private X11 settings, then saves independent layouts.
     *
     * @throws IOException if the fixture cannot be read or saved
     */
    @Test
    void migratesVersionThreeAndPreservesSavedKeyboardLayouts() throws IOException {
        var source = config();
        var profile = source.getProfiles().getFirst();
        var target = profile.sshTarget();
        target.setX11Mode(X11Mode.AUTOMATIC);
        target.setAllowPrivateX11(true);
        target.setRootlessX11(true);
        var direct = new DesktopEndpoint("direct", "Direct", DesktopProtocol.RDP,
                "office.example.test", 3389, null, "office.example.test", null, null);
        var forwarded = new DesktopEndpoint("via-ssh", "Forwarded", DesktopProtocol.RDP,
                "localhost", 3389, target.getId(), "lab.example.test", null, null);
        profile.getDesktopEndpoints().addAll(java.util.List.of(direct, forwarded));

        var gson = new com.google.gson.Gson();
        var stored = gson.toJsonTree(source).getAsJsonObject();
        stored.addProperty("schemaVersion", 3);
        stored.remove("keyboardSource");
        var storedProfile = stored.getAsJsonArray("profiles").get(0).getAsJsonObject();
        storedProfile.remove("kvmEndpoints");
        storedProfile.getAsJsonArray("targets").get(0).getAsJsonObject().remove("x11KeyboardLayout");
        for (var desktop : storedProfile.getAsJsonArray("desktopEndpoints")) {
            desktop.getAsJsonObject().remove("keyboardLayout");
            desktop.getAsJsonObject().remove("rdpTargetKeys");
        }
        Path file = temp.resolve("v3.json");
        Files.writeString(file, stored.toString());
        var repository = new ConfigurationRepository(file);
        var loaded = repository.load();
        assertEquals(stored.toString(), Files.readString(file));
        assertEquals(gson.toJsonTree(source), gson.toJsonTree(loaded));

        loaded.setKeyboardSource(KeyboardSource.GERMAN_APPLE);
        var edited = loaded.getProfiles().getFirst();
        edited.sshTarget().setX11KeyboardLayout(X11KeyboardLayout.GERMAN);
        edited.getDesktopEndpoints().clear();
        edited.getDesktopEndpoints().addAll(java.util.List.of(
                new DesktopEndpoint(direct.id(), direct.name(), direct.protocol(), direct.host(),
                        direct.port(), direct.sshTargetId(), direct.windowsHost(), null, null,
                        RdpKeyboardLayout.GERMAN, true),
                new DesktopEndpoint(forwarded.id(), forwarded.name(), forwarded.protocol(),
                        forwarded.host(), forwarded.port(), forwarded.sshTargetId(),
                        forwarded.windowsHost(), null, null, RdpKeyboardLayout.US)));
        repository.save(loaded);
        assertEquals(gson.toJsonTree(loaded), gson.toJsonTree(new ConfigurationRepository(file).load()));
    }

    /**
     * Restores independent global and connection rule sets after reload and snapshots them per session.
     *
     * @throws IOException if the fixture cannot be saved or loaded
     */
    @Test
    void keyboardRulesRoundTripWithIndependentSnapshots() throws IOException {
        var settings = config();
        var profile = settings.getProfiles().getFirst();
        var plain = new KeyboardRule(KeyCode.L, java.util.Set.of(KeyCode.ALT), "@", null, java.util.Set.of());
        var shifted = new KeyboardRule(KeyCode.L, java.util.Set.of(KeyCode.ALT), null,
                KeyCode.DIGIT2, java.util.Set.of(KeyCode.SHIFT));
        var global = new KeyboardRuleSet("text", "Text", java.util.List.of(plain));
        var alternate = new KeyboardRuleSet("keys", "Chords", java.util.List.of(shifted));
        settings.getKeyboardRuleSets().addAll(java.util.List.of(global, alternate));
        settings.setDefaultKeyboardRuleSetId(global.id());
        profile.sshTarget().setKeyboardRuleSetId("");
        var desktop = new DesktopEndpoint("rdp", "Office", DesktopProtocol.RDP, "windows", 3389,
                null, "windows", "user", null, RdpKeyboardLayout.US, false, alternate.id());
        profile.getDesktopEndpoints().add(desktop);
        var repository = new ConfigurationRepository(temp.resolve("rules.json"));
        repository.save(settings);
        var loaded = repository.load();
        var reloaded = loaded.getProfiles().getFirst();
        var inherited = loaded.resolveKeyboardRules(null);
        assertEquals(java.util.List.of(plain), inherited);
        assertEquals(java.util.List.of(shifted),
                loaded.resolveKeyboardRules(reloaded.getDesktopEndpoints().getFirst().keyboardRuleSetId()));
        assertTrue(loaded.resolveKeyboardRules(reloaded.sshTarget().getKeyboardRuleSetId()).isEmpty());
        loaded.setDefaultKeyboardRuleSetId(alternate.id());
        assertEquals(java.util.List.of(plain), inherited);
        assertEquals(java.util.List.of(shifted), loaded.resolveKeyboardRules(null));
        assertThrows(UnsupportedOperationException.class, () -> inherited.add(shifted));
        assertThrows(IllegalArgumentException.class,
                () -> new KeyboardRuleSet("duplicate", "Duplicate", java.util.List.of(plain, shifted)));
        loaded.getKeyboardRuleSets().remove(alternate);
        assertThrows(IllegalArgumentException.class, () -> repository.save(loaded));
    }

    /**
     * Restores a KVM-only profile without probing DNS, and retains an explicit HTTPS port.
     *
     * @throws IOException if the fixture cannot be saved or loaded
     */
    @Test
    void persistsKvmOnlyProfilesAndRejectsUnsupportedUrls() throws IOException {
        var config = new AppConfig();
        var profile = new Profile();
        profile.setName("KVM devices");
        var first = new KvmEndpoint("first", "JetKVM 1", "http://jetkvm1/");
        var second = new KvmEndpoint("second", "JetKVM 2", "http://jetkvm2/");
        var tls = new KvmEndpoint("tls", "HTTPS KVM", "https://kvm.fixture.invalid:8443/console");
        profile.getKvmEndpoints().addAll(java.util.List.of(first, second, tls));
        config.getProfiles().add(profile);
        Path file = temp.resolve("kvm.json");
        new ConfigurationRepository(file).save(config);
        var loaded = new ConfigurationRepository(file).load().getProfiles().getFirst();
        assertNull(loaded.sshTarget());
        assertTrue(loaded.getDesktopEndpoints().isEmpty());
        assertEquals(java.util.List.of(first, second, tls), loaded.getKvmEndpoints());
        assertEquals(8443, loaded.getKvmEndpoints().getLast().uri().getPort());
        for (String invalid : java.util.List.of("jetkvm1", "ftp://jetkvm1", "https://",
                "http://bad host/", "http://user:pass@jetkvm1/", "http://jetkvm1:0/",
                "https://jetkvm1:65536/", "https://jetkvm1:/")) {
            assertThrows(IllegalArgumentException.class, () -> new KvmEndpoint("invalid", "Invalid", invalid));
        }
        profile.getKvmEndpoints().add(new KvmEndpoint("other", first.name(), "http://other/"));
        assertThrows(IllegalArgumentException.class, () -> Configurations.validate(config));
    }

    /**
     * Persists direct and tunneled endpoints and rejects invalid desktop routes.
     *
     * @throws Exception if the fixture cannot be saved or read
     */
    @Test
    void validatesAndPersistsDesktopEndpoints() throws Exception {
        var settings = config();
        Profile mixed = settings.getProfiles().getFirst();
        var vnc = new DesktopEndpoint("vnc", "Lab", DesktopProtocol.VNC, "localhost", 5900,
                mixed.sshTarget().getId(), null, null, null);
        mixed.getDesktopEndpoints().add(vnc);
        var desktop = new Profile();
        desktop.setName("Desktop only");
        var rdp = new DesktopEndpoint("rdp", "Office", DesktopProtocol.RDP, "10.0.0.5",
                3389, null, "office.example.test", "user", "OFFICE");
        desktop.getDesktopEndpoints().add(rdp);
        settings.getProfiles().add(desktop);
        var repository = new ConfigurationRepository(temp.resolve("config.json"));
        repository.save(settings);
        AppConfig loaded = repository.load();
        assertEquals(vnc, loaded.getProfiles().getFirst().getDesktopEndpoints().getFirst());
        assertEquals(rdp, loaded.getProfiles().getLast().getDesktopEndpoints().getFirst());
        assertNull(loaded.getProfiles().getLast().sshTarget());

        assertThrows(IllegalArgumentException.class,
                () -> Configurations.validateDesktopEndpoint(vnc, new SshConfig()));
        assertThrows(IllegalArgumentException.class,
                () -> Configurations.validateDesktopEndpoint(new DesktopEndpoint("id", "VNC",
                        DesktopProtocol.VNC, "localhost", 5900, null, null, null, null), null));
        assertThrows(IllegalArgumentException.class,
                () -> Configurations.validateDesktopEndpoint(new DesktopEndpoint("id", "RDP",
                        DesktopProtocol.RDP, "localhost", 65536, null, "localhost", null, null), null));
        mixed.getDesktopEndpoints().add(rdp);
        assertThrows(IllegalArgumentException.class, () -> Configurations.validate(settings));
    }

    /**
     * Persisting and loading through the repository preserves stable identities.
     *
     * @throws Exception if preparing, reading or updating the test fixture fails
     */
    @Test
    void savesAndLoadsActualRepositoryAndPreservesIdentity() throws Exception {
        Path file = temp.resolve("nested/config.json");
        ConfigurationRepository r = new ConfigurationRepository(file);
        AppConfig c = config();
        r.save(c);
        AppConfig loaded = r.load();
        assertEquals(c.getProfiles().getFirst().getId(), loaded.getProfiles().getFirst().getId());
        assertFalse(Files.readString(file).contains("connected"));
        loaded.getProfiles().getFirst().setName("Renamed");
        r.save(loaded);
        assertEquals(c.getProfiles().getFirst().getId(), r.load().getProfiles().getFirst().getId());
    }

    /**
     * A malformed file blocks subsequent saves and retains its original bytes.
     *
     * @throws Exception if preparing, reading or updating the test fixture fails
     */
    @Test
    void malformedFileLocksSaveWithoutChangingBytes() throws Exception {
        Path file = temp.resolve("config.json");
        Files.writeString(file, "broken JSON");
        ConfigurationRepository r = new ConfigurationRepository(file);
        assertThrows(IOException.class, r::load);
        assertThrows(IOException.class, () -> r.save(config()));
        assertEquals("broken JSON", Files.readString(file));
    }

    /**
     * Absent and unsupported schema versions prevent loading.
     *
     * @throws Exception if preparing, reading or updating the test fixture fails
     */
    @Test
    void unsupportedVersionAndMissingVersionCannotLoad() throws Exception {
        for (String text : new String[] {"{\"schemaVersion\":999,\"profiles\":[]}", "{}", "null"}) {
            Path file = temp.resolve("config.json");
            Files.writeString(file, text);
            assertThrows(IOException.class, () -> new ConfigurationRepository(file).load());
            assertEquals(text, Files.readString(file));
        }
    }

    /**
     * Missing identifiers and fractional schema versions are rejected.
     *
     * @throws Exception if preparing, reading or updating the test fixture fails
     */
    @Test
    void rejectsMissingStableIdsAndFractionalSchemaVersions() throws Exception {
        var gson = new com.google.gson.Gson();
        var tree = gson.toJsonTree(config()).getAsJsonObject();
        tree.getAsJsonArray("profiles").get(0).getAsJsonObject().remove("id");
        Path file = temp.resolve("config.json");
        Files.writeString(file, tree.toString());
        assertThrows(IOException.class, () -> new ConfigurationRepository(file).load());
        Files.writeString(file, "{\"schemaVersion\":1.5,\"profiles\":[]}");
        assertThrows(IOException.class, () -> new ConfigurationRepository(file).load());
    }

    /**
     * A failed replacement preserves the prior document and removes staging output.
     *
     * @throws Exception if preparing, reading or updating the test fixture fails
     */
    @Test
    void failedReplacementPreservesPreviousDocumentAndRemovesTemporaryFile() throws Exception {
        Path file = temp.resolve("config.json");
        new ConfigurationRepository(file).save(config());
        String before = Files.readString(file);
        ConfigurationRepository failing =
                new ConfigurationRepository(file) {
                    @Override
                    protected void replace(Path a, Path b) throws IOException {
                        throw new IOException("injected failure");
                    }
                };
        assertThrows(IOException.class, () -> failing.save(config()));
        assertEquals(before, Files.readString(file));
        try (var files = Files.list(temp)) {
            assertEquals(1, files.count());
        }
    }

    /** Duplicate names, unresolved assignments and duplicate ports are rejected. */
    @Test
    void rejectsDuplicateNamesDanglingAssignmentsAndDuplicatePorts() {
        AppConfig c = config();
        Profile duplicate = config().getProfiles().getFirst();
        c.getProfiles().add(duplicate);
        assertThrows(IllegalArgumentException.class, () -> Configurations.validate(c));
        c.getProfiles().removeLast();
        SshConfig t = c.getProfiles().getFirst().getTargets().getFirst();
        t.getAssignments().add(new CommandAssignment("missing", CommandEvent.AFTER_SSH_CONNECTED));
        assertThrows(IllegalArgumentException.class, () -> Configurations.validate(c));
        t.getAssignments().clear();
        t.getPortMappings().add(new PortMapping());
        t.getPortMappings().add(new PortMapping());
        assertThrows(IllegalArgumentException.class, () -> Configurations.validate(c));
    }

    /** Checks the application configuration path against the native directory convention. */
    @Test
    void nativeDirectoryResolution() {
        Path home = temp.resolve("home");
        assertEquals(
                home.resolve("Library/Application Support/SSHAutoConnect"),
                de.neitzel.core.config.ApplicationDirectories.configurationDirectory(
                        "SSHAutoConnect", "macOS", home, java.util.Map.of()));
        assertEquals(
                temp.resolve("xdg/SSHAutoConnect"),
                de.neitzel.core.config.ApplicationDirectories.configurationDirectory(
                        "SSHAutoConnect",
                        "Linux",
                        home,
                        java.util.Map.of("XDG_CONFIG_HOME", temp.resolve("xdg").toString())));
        assertEquals(
                temp.resolve("roaming/SSHAutoConnect"),
                de.neitzel.core.config.ApplicationDirectories.configurationDirectory(
                        "SSHAutoConnect",
                        "Windows 11",
                        home,
                        java.util.Map.of("APPDATA", temp.resolve("roaming").toString())));
    }

    /**
     * Migration retains the source and converts commands without enabling disabled stops.
     *
     * @throws Exception if preparing, reading or updating the test fixture fails
     */
    @Test
    void migrationPreservesSourceAndConvertsNamedCommandsWithoutEnablingStops() throws Exception {
        Path legacy = temp.resolve("legacy.json");
        String original =
                "{\"Office\":{\"hostname\":\"host\",\"username\":\"user\",\"password\":\"private-secret\",\"connected\":true,\"autoConnect\":true,\"portMappings\":[{\"localPort\":8080,\"remotePort\":80,\"startCommand\":\"start"
                    + " service\",\"stopCommand\":\"stop service\"}]}}";
        Files.writeString(legacy, original);
        var review = LegacyMigration.read(legacy);
        SshConfig t = review.config().getProfiles().getFirst().getTargets().getFirst();
        assertTrue(t.isAutoConnect());
        assertFalse(t.isSaveCredentials());
        assertEquals("private-secret", review.credentials().get(t.getId()).password());
        assertEquals("Start 1:", t.getCommands().getFirst().getName());
        assertEquals("Stop 1:", t.getCommands().getLast().getName());
        assertEquals(1, t.getPortMappings().getFirst().getAssignments().size());
        assertEquals(
                t.getCommands().getFirst().getId(),
                t.getPortMappings().getFirst().getAssignments().getFirst().getCommandId());
        assertEquals(original, Files.readString(legacy));
        Path migrated = temp.resolve("config.json");
        new ConfigurationRepository(migrated).save(review.config());
        assertFalse(Files.readString(migrated).contains("private-secret"));
        assertFalse(review.toString().contains("private-secret"));
    }

    /**
     * Invalid legacy data remains available for correction or explicit exclusion.
     *
     * @throws Exception if preparing, reading or updating the test fixture fails
     */
    @Test
    void invalidLegacyEntriesRemainForCorrectionOrExplicitExclusion() throws Exception {
        Path legacy = temp.resolve("legacy.json");
        Files.writeString(
                legacy, "{\"bad\":null,\"valid\":{\"hostname\":\"host\",\"username\":\"user\"}}");
        var review = LegacyMigration.read(legacy);
        assertEquals(2, review.config().getProfiles().size());
        assertThrows(
                IllegalArgumentException.class, () -> Configurations.validate(review.config()));
        review.config().getProfiles().removeFirst();
        assertDoesNotThrow(() -> Configurations.validate(review.config()));
    }
}
