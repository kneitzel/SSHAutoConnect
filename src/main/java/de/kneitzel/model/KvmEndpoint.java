package de.kneitzel.model;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Named browser endpoint for a KVM device's web interface.
 *
 * @param id stable identity of the endpoint
 * @param name display name within its profile
 * @param url HTTP or HTTPS address as entered by the operator
 */
public record KvmEndpoint(String id, String name, String url) {
    /**
     * Validates the address syntactically without contacting the device.
     * @throws IllegalArgumentException if identity, name or address is missing or invalid
     */
    public KvmEndpoint {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("KVM endpoint ID is required.");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("KVM endpoint name is required.");
        name = name.strip();
        if (url == null || url.isBlank()) throw new IllegalArgumentException("Enter the device's HTTP or HTTPS URL.");
        url = url.strip();
        parseAddress(url);
    }

    /**
     * Gets the address that the embedded browser should load.
     *
     * @return validated device URI
     */
    public URI uri() {
        return parseAddress(url);
    }

    /**
     * Checks the scheme, host, user information and optional port.
     *
     * @param value endpoint address
     * @return parsed device URI
     * @throws IllegalArgumentException if the value is not a valid device URL
     */
    private static URI parseAddress(String value) {
        try {
            URI address = new URI(value).parseServerAuthority();
            boolean supportedScheme = "http".equalsIgnoreCase(address.getScheme())
                    || "https".equalsIgnoreCase(address.getScheme());
            if (!supportedScheme || address.getHost() == null) {
                throw new IllegalArgumentException("Enter an HTTP or HTTPS URL with a device hostname or IP address.");
            }
            if (address.getUserInfo() != null)
                throw new IllegalArgumentException("Enter the device address without a username or password.");
            if (address.getPort() == 0 || address.getPort() > 65535 || address.getRawAuthority().endsWith(":"))
                throw new IllegalArgumentException("The URL port must be 1–65535.");
            return address;
        } catch (URISyntaxException ex) {
            throw new IllegalArgumentException("Enter a valid HTTP or HTTPS URL for the device.", ex);
        }
    }

    /** {@inheritDoc} */
    @Override public String toString() { return name; }
}
