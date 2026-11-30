package de.kneitzel.model;

import de.kneitzel.SshConfig;

import lombok.Getter;
import lombok.Setter;

import java.util.*;

/** Named configuration grouping SSH targets. */
@Getter
@Setter
public class Profile {

    /** Creates an instance of {@code Profile}. */
    public Profile() {}

    /** Stable identity preserved across profile renames. */
    private String id = UUID.randomUUID().toString();
    /** User-facing profile label. */
    private String name = "New profile";
    /** Configured SSH targets belonging to this profile. */
    private List<SshConfig> targets = new ArrayList<>();

    @Override
    public String toString() {
        return name;
    }
}
