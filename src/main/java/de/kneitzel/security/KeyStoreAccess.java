package de.kneitzel.security;

/** Never falls back to disk. Null means a missing key; exceptions mean unavailable storage. */
public interface KeyStoreAccess {
    /**
     * Reads an encoded key from the operating system's credential store.
     *
     * @param id key identifier from the stored credential envelope
     * @return stored key or null when the identifier is unknown
     * @throws Exception if the operating system credential store cannot complete the request
     */
    String read(String id) throws Exception;

    /**
     * Stores an encoded key under the supplied identifier.
     *
     * @param id identifier under which to retain the key
     * @param value encoded encryption key to retain under this identifier
     * @throws Exception if the operating system credential store cannot complete the request
     */
    void write(String id, String value) throws Exception;
}
