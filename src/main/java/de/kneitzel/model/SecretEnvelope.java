package de.kneitzel.model;

/**
 * Serialized authenticated ciphertext and the reference to its OS-protected key.
 *
 * @param version credential envelope format version
 * @param keyId reference to the OS-protected encryption key
 * @param nonce per-encryption initialization nonce
 * @param ciphertext encoded authenticated ciphertext
 */
public record SecretEnvelope(int version, String keyId, String nonce, String ciphertext) {}
