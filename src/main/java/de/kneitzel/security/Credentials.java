package de.kneitzel.security;

/**
 * Session authentication material for password and private-key authentication.
 *
 * @param password SSH login password
 * @param passphrase secret for unlocking the SSH private key
 */
public record Credentials(String password, String passphrase) {
    /** Credentials with both optional secrets empty. */
    public static final Credentials EMPTY = new Credentials("", "");

    @Override
    public String toString() {
        return "Credentials[redacted]";
    }
}
