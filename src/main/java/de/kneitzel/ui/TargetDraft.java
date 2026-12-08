package de.kneitzel.ui;

import de.kneitzel.model.X11ForwardingMode;
import de.kneitzel.model.X11Mode;
import de.kneitzel.model.X11KeyboardLayout;

import lombok.Getter;
import lombok.Setter;

/** Stable presentation draft, with no secrets or nested model cache entries. */
@Getter
@Setter
public class TargetDraft {

    /** Creates an instance of {@code TargetDraft}. */
    public TargetDraft() {}

    /** Editable profile label, kept separately from the target name. */
    private String profileName = "";
    /** Editable target label. */
    private String name = "";
    /** Hostname or address entered for the SSH server. */
    private String hostname = "";
    /** SSH port text pending conversion and validation. */
    private String port = "22";
    /** Login name entered for the SSH session. */
    private String username = "";
    /** Optional private-key path entered in the form. */
    private String privateKeyPath = "";
    /** Terminal command entered for interactive SSH. */
    private String xtermCommand = "xterm";
    /** Optional local X11 display string. */
    private String x11Display = "";
    /** Optional local xauth executable path. */
    private String xauthPath = "";
    /** X11 forwarding applied to ordinary terminal tabs on this profile's connection. */
    private X11ForwardingMode x11Forwarding = X11ForwardingMode.DISABLED;
    /** Whether the profile requests trusted X11 forwarding. */
    private boolean trustedX11;
    /** Backend choice for newly opened X11 terminals. */
    private X11Mode x11Mode = X11Mode.WEIRDX_FIRST;
    /** Allows automatic mode to use the private display's shared trust domain. */
    private boolean allowPrivateX11;
    /** Whether the integrated display uses separate native windows. */
    private boolean rootlessX11;
    /** Initial virtual keyboard layout selected for the integrated display. */
    private X11KeyboardLayout x11KeyboardLayout = X11KeyboardLayout.US;
    /** Remote directory proposed for uploads. */
    private String uploadDirectory = "/tmp/";
    /** Whether the edited target should connect at startup. */
    private boolean autoConnect;
    /** Whether saving this draft may persist encrypted credentials. */
    private boolean saveCredentials;
}
