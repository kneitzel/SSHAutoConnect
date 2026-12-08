package de.kneitzel.model;

import de.kneitzel.SshConfig;

import lombok.Getter;
import lombok.Setter;

import java.util.*;

/** Named configuration grouping an optional SSH target, remote desktops and KVM devices. */
@Getter
@Setter
public class Profile {

    /** Creates an instance of {@code Profile}. */
    public Profile() {}

    /** Stable identity preserved across profile renames. */
    private String id = UUID.randomUUID().toString();
    /** User-facing profile label. */
    private String name = "New profile";
    /** The optional SSH target, stored in the original target collection. */
    private List<SshConfig> targets = new ArrayList<>();
    /** Ordered named RDP and VNC endpoints belonging to the profile. */
    private List<DesktopEndpoint> desktopEndpoints = new ArrayList<>();
    /** Ordered named browser endpoints for KVM devices. */
    private List<KvmEndpoint> kvmEndpoints = new ArrayList<>();

    /**
     * Locates the optional SSH target for this profile.
     * @return SSH target when configured, otherwise null
     */
    public SshConfig sshTarget() {
        return targets.isEmpty() ? null : targets.getFirst();
    }

    @Override
    public String toString() {
        return name;
    }
}
