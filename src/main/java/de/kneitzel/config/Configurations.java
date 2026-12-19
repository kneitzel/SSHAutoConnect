package de.kneitzel.config;

import com.google.gson.Gson;

import de.kneitzel.*;
import de.kneitzel.model.*;

import java.util.*;

/** Copies configuration drafts and enforces invariants shared by storage and editing. */
public final class Configurations {
    /** Codec used to make detached copies of configuration models. */
    private static final Gson GSON = new Gson();

    /** Restricts construction of this collection of validation functions. */
    private Configurations() {}

    /**
     * Makes a detached JSON round-trip copy of a configuration value.
     *
     * @param <T> value type carried by the operation
     * @param value configuration value to copy independently of its source
     * @param type runtime type used to deserialize the copied value
     * @return detached copy of the supplied configuration value
     */
    public static <T> T copy(T value, Class<T> type) {
        return GSON.fromJson(GSON.toJson(value), type);
    }

    /**
     * Compares saved and edited SSH settings for a reconnect decision.
     *
     * @param before original target settings
     * @param after validated target settings
     * @return whether the persisted settings are equivalent
     */
    public static boolean same(SshConfig before, SshConfig after) {
        return GSON.toJsonTree(before).equals(GSON.toJsonTree(after));
    }

    /**
     * Checks the profile shape that was required by the original schema.
     *
     * @param config source document as read, before changing its version
     */
    static void validateVersionOneProfiles(AppConfig config) {
        require(config.getProfiles() != null, "Profiles missing");
        for (Profile profile : config.getProfiles()) {
            require(profile != null && profile.getTargets() != null && profile.getTargets().size() == 1,
                    "Version 1 requires one SSH target per profile");
            require(profile.getDesktopEndpoints() != null && profile.getDesktopEndpoints().isEmpty(),
                    "Desktop endpoints require configuration version 2");
        }
    }

    /**
     * Checks schema, stable identities, references and target settings before persistence.
     *
     * @param config configuration document or target settings to use
     */
    public static void validate(AppConfig config) {
        require(
                config != null && config.getSchemaVersion() == AppConfig.VERSION,
                "Unsupported configuration version");
        require(
                config.getCleanupTimeoutSeconds() > 0 && config.getCleanupTimeoutSeconds() <= 3600,
                "Cleanup timeout must be 1–3600 seconds");
        require(config.getFileRoots() != null && !config.getFileRoots().isEmpty(),
                "Choose at least one local file location");
        for (String root : config.getFileRoots())
            require(root != null && (Set.of("Home", "Computer", "Drives").contains(root)
                    || java.nio.file.Path.of(root).isAbsolute()), "Use Home, Computer, Drives or an absolute path");
        require(config.getMaxTransfers() >= 1 && config.getMaxTransfers() <= AppConfig.MAX_TRANSFERS,
                "Maximum transfers must be 1–16");
        require(config.getKeyboardSource() != null, "Unknown local keyboard source");
        require(config.getKeyboardRuleSets() != null, "Keyboard rule sets missing");
        Set<String> ruleSetIds = new HashSet<>(), ruleSetNames = new HashSet<>();
        for (KeyboardRuleSet set : config.getKeyboardRuleSets()) {
            require(set != null, "Null keyboard rule set");
            id(ruleSetIds, set.id());
            text(set.name(), "Keyboard rule-set name");
            require(ruleSetNames.add(set.name()), "Duplicate keyboard rule-set name: " + set.name());
        }
        validateRuleSetReference(config.getDefaultKeyboardRuleSetId(), ruleSetIds);
        require(config.getProfiles() != null, "Profiles missing");
        Set<String> ids = new HashSet<>(), names = new HashSet<>();
        for (Profile p : config.getProfiles()) {
            require(p != null, "Null profile");
            id(ids, p.getId());
            text(p.getName(), "Profile name");
            require(names.add(p.getName().strip()), "Duplicate profile name: " + p.getName());
            require(p.getTargets() != null && p.getTargets().size() <= 1,
                    "A profile can have at most one SSH target");
            require(p.getDesktopEndpoints() != null, "Desktop endpoints missing");
            require(p.getKvmEndpoints() != null, "KVM endpoints missing");
            require(!p.getTargets().isEmpty() || !p.getDesktopEndpoints().isEmpty()
                            || !p.getKvmEndpoints().isEmpty(),
                    "Add an SSH target, desktop endpoint or KVM endpoint");
            if (!p.getTargets().isEmpty()) {
                SshConfig target = p.getTargets().getFirst();
                validateTarget(ids, target);
                validateRuleSetReference(target.getKeyboardRuleSetId(), ruleSetIds);
            }
            Set<String> endpointNames = new HashSet<>();
            for (DesktopEndpoint endpoint : p.getDesktopEndpoints()) {
                validateDesktopEndpoint(endpoint, p.sshTarget());
                validateRuleSetReference(endpoint.keyboardRuleSetId(), ruleSetIds);
                id(ids, endpoint.id());
                require(endpointNames.add(endpoint.name().strip()),
                        "Duplicate desktop endpoint name: " + endpoint.name());
            }
            Set<String> kvmNames = new HashSet<>();
            for (KvmEndpoint endpoint : p.getKvmEndpoints()) {
                require(endpoint != null, "KVM endpoint missing");
                id(ids, endpoint.id());
                text(endpoint.name(), "KVM endpoint name");
                require(kvmNames.add(endpoint.name()), "Duplicate KVM endpoint name: " + endpoint.name());
            }
        }
    }

    /**
     * Checks that an explicit rule-set reference exists.
     *
     * @param reference a stable ID, null to inherit, or empty for built-in behavior
     * @param ids currently available rule-set IDs
     */
    private static void validateRuleSetReference(String reference, Set<String> ids) {
        require(reference == null || reference.isEmpty() || ids.contains(reference),
                "Unknown keyboard rule set: " + reference);
    }

    /**
     * Validates protocol settings and the optional route against the profile's target.
     *
     * @param endpoint endpoint to validate
     * @param target the owning profile's enabled SSH target, or null
     */
    public static void validateDesktopEndpoint(DesktopEndpoint endpoint, SshConfig target) {
        require(endpoint != null, "Desktop endpoint missing");
        text(endpoint.name(), "Desktop endpoint name");
        text(endpoint.host(), "Desktop host");
        port(endpoint.port());
        require(endpoint.protocol() != null, "Desktop protocol is required");
        require(endpoint.keyboardLayout() != null, "Unknown Windows keyboard layout");
        if (endpoint.sshTargetId() != null)
            require(target != null && endpoint.sshTargetId().equals(target.getId()),
                    "Desktop endpoint " + endpoint.name() + " needs this profile's SSH target");
        if (endpoint.protocol() == DesktopProtocol.RDP) {
            text(endpoint.windowsHost(), "Windows certificate name");
        } else {
            require(!endpoint.rdpTargetKeys(), "Target-key mode is only available for RDP");
            require(endpoint.sshTargetId() != null, "VNC requires an SSH route");
            require(endpoint.keyboardLayout() == RdpKeyboardLayout.LEGACY,
                    "Windows keyboard layout requires an RDP endpoint");
        }
    }

    /**
     * Validates an SSH target, its credentials, and its command and forwarding identities.
     *
     * @param ids stable identifiers already encountered in the document
     * @param t SSH target to validate
     */
    private static void validateTarget(Set<String> ids, SshConfig t) {
        require(t != null, "Null target");
        id(ids, t.getId());
        text(t.getName(), "Target name");
        text(t.getHostname(), "Hostname");
        text(t.getUsername(), "Username");
        port(t.getPort());
        require(t.getX11Forwarding() != null, "Unknown X11 forwarding policy");
        require(t.getX11Mode() != null, "Unknown X11 display mode");
        require(t.getX11KeyboardLayout() != null, "Unknown integrated X11 keyboard layout");
        require(
                !t.getHostname().startsWith("-") && !t.getUsername().startsWith("-"),
                "Host/user must not start with '-' ");
        require(
                t.getCommands() != null
                        && t.getPortMappings() != null
                        && t.getAssignments() != null,
                "Missing target lists");
        Set<String> commands = new HashSet<>();
        Set<String> commandNames = new HashSet<>();
        for (NamedCommand c : t.getCommands()) {
            require(c != null, "Null command");
            id(ids, c.getId());
            commands.add(c.getId());
            text(c.getName(), "Command name");
            text(c.getCommand(), "Command text");
            require(commandNames.add(c.getName().strip()), "Duplicate command name");
            require(
                    c.getTimeoutSeconds() > 0 && c.getTimeoutSeconds() <= 3600,
                    "Command timeout must be 1–3600 seconds");
        }
        assignments(ids, commands, t.getAssignments(), true);
        Set<Integer> ports = new HashSet<>();
        for (PortMapping m : t.getPortMappings()) {
            require(m != null, "Null mapping");
            id(ids, m.getId());
            port(m.getLocalPort());
            port(m.getRemotePort());
            require(ports.add(m.getLocalPort()), "Duplicate local forwarding port");
            assignments(ids, commands, m.getAssignments(), false);
        }
        SecretEnvelope e = t.getEncryptedCredentials();
        if (e != null) {
            require(t.isSaveCredentials(), "Stored credentials require opt-in");
            require(e.version() == 1, "Unsupported credential envelope");
            text(e.keyId(), "Credential key ID");
            text(e.nonce(), "Credential nonce");
            text(e.ciphertext(), "Credential ciphertext");
        }
    }

    /**
     * Validates command references, event scope and assignment identities.
     *
     * @param ids stable identifiers already encountered
     * @param commands identifiers of available named commands
     * @param list ordered command assignments or their view
     * @param session true for assignments scoped to the SSH session rather than a forwarding
     */
    private static void assignments(
            Set<String> ids, Set<String> commands, List<CommandAssignment> list, boolean session) {
        require(list != null, "Missing event assignments");
        for (CommandAssignment a : list) {
            require(a != null, "Null assignment");
            id(ids, a.getId());
            require(commands.contains(a.getCommandId()), "Unknown assigned command");
            require(
                    a.getEvent() != null && a.getEvent().sessionEvent() == session,
                    "Invalid command event scope");
        }
    }

    /**
     * Records a nonblank identifier and rejects a duplicate within its scope.
     *
     * @param ids stable identifiers already encountered
     * @param id stable identifier used for lookup
     */
    private static void id(Set<String> ids, String id) {
        text(id, "ID");
        require(ids.add(id), "Duplicate ID");
    }

    /**
     * Rejects a blank required text field.
     *
     * @param value required field content
     * @param label field label used in validation errors
     */
    private static void text(String value, String label) {
        require(value != null && !value.isBlank() && !value.contains("\0"), label + " is required");
    }

    /**
     * Checks that a TCP port fits the valid endpoint range.
     *
     * @param value TCP port number to check
     */
    private static void port(int value) {
        require(value > 0 && value <= 65535, "Port must be 1–65535");
    }

    /**
     * Rejects a configuration invariant with the supplied diagnostic.
     *
     * @param condition condition that must hold
     * @param message diagnostic or progress text shown to the operator
     */
    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
