package de.kneitzel;

import de.kneitzel.model.*;

import lombok.Getter;
import lombok.Setter;

import java.util.*;

/** Persisted target settings; runtime session/credentials are owned separately. */
@Getter
@Setter
public class SshConfig {

    /** Creates an instance of {@code SshConfig}. */
    public SshConfig() {}

    /** Stable target identity used for connection state and credential protection. */
    private String id = UUID.randomUUID().toString();
    /** Target label displayed in the profile editor. */
    private String name = "SSH target";
    /** SSH server hostname or address. */
    private String hostname = "";
    /** TCP port on which the SSH server accepts connections. */
    private int port = 22;
    /** SSH login name. */
    private String username = "";
    /** Filesystem path of the optional private key. */
    private String privateKeyPath = "";
    /** Whether credentials may be retained in encrypted storage. */
    private boolean saveCredentials;
    /** Encrypted credentials associated with this target identity. */
    private SecretEnvelope encryptedCredentials;
    /** Whether the target should connect during application startup. */
    private boolean autoConnect;
    /** Terminal command configured for interactive SSH on supported desktops. */
    private String xtermCommand = "xterm";
    /** Optional local display override for the X11 terminal. */
    private String x11Display = "";
    /** Optional absolute path to the local xauth executable. */
    private String xauthPath = "";
    /** X11 forwarding applied to ordinary terminal tabs on this profile's connection. */
    private X11ForwardingMode x11Forwarding = X11ForwardingMode.DISABLED;
    /** Whether this profile explicitly requests trusted X11 forwarding. */
    private boolean trustedX11;
    /** Backend choice for newly opened X11 terminals. */
    private X11Mode x11Mode = X11Mode.WEIRDX_FIRST;
    /** Allows automatic mode to use the private display's shared trust domain. */
    private boolean allowPrivateX11;
    /** Presents integrated X11 toplevels in separate native windows. */
    private boolean rootlessX11;
    /** Initial virtual keyboard layout for this target's integrated display. */
    private X11KeyboardLayout x11KeyboardLayout = X11KeyboardLayout.US;
    /** Keyboard rule-set ID, null to inherit the default, or empty for built-in behavior. */
    private String keyboardRuleSetId;
    /** Initial remote directory for uploads. */
    private String uploadDirectory = "/tmp/";
    /** Local forwarding rules in configured order. */
    private List<PortMapping> portMappings = new ArrayList<>();
    /** Named remote commands available to this target. */
    private List<NamedCommand> commands = new ArrayList<>();
    /** Ordered commands assigned to SSH session events. */
    private List<CommandAssignment> assignments = new ArrayList<>();

    @Override
    public String toString() {
        return name;
    }
}
