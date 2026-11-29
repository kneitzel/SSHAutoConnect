package de.kneitzel.security;

import com.github.javakeyring.Keyring;

/** Accesses the platform keyring through a service namespace. */
public final class NativeKeyStore implements KeyStoreAccess {
    /** Namespace under which the OS credential store indexes keys. */
    private final String service;

    /** Uses the production application service namespace. */
    public NativeKeyStore() {
        this("de.kneitzel.SSHAutoConnect");
    }

    /**
     * Uses the specified credential-store namespace.
     *
     * @param service namespace in the native credential store
     */
    public NativeKeyStore(String service) {
        this.service = service;
    }

    @Override
    public synchronized String read(String id) throws Exception {
        try (Keyring keyring = Keyring.create()) {
            return keyring.getPassword(service, id);
        }
    }

    @Override
    public synchronized void write(String id, String value) throws Exception {
        try (Keyring keyring = Keyring.create()) {
            keyring.setPassword(service, id, value);
        }
    }

    /**
     * Removes a key from this service namespace.
     *
     * @param id identifier of the credential-store entry to remove
     * @throws Exception if the operating system credential store cannot complete the request
     */
    public synchronized void delete(String id) throws Exception {
        try (Keyring keyring = Keyring.create()) {
            keyring.deletePassword(service, id);
        }
    }
}
