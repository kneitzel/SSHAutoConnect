package de.kneitzel.runtime;

import java.nio.file.Path;

/**
 * An absolute address on a local volume or a particular SSH connection.
 * @param target captured coordinator, null for local files
 * @param path native local or slash-separated remote address
 */
public record FileLocation(TargetCoordinator target, String path) {
    /**
     * Normalizes local paths to absolute addresses.
     * @throws IllegalArgumentException for relative remote paths or malformed local paths
     */
    public FileLocation {
        if (target == null) path = Path.of(path).toAbsolutePath().normalize().toString();
        else if (!path.startsWith("/")) throw new IllegalArgumentException("Expected absolute SFTP path");
    }

    /**
     * Resolves one literal component, including names supplied by a remote server.
     * @param name single filename
     * @return child within this directory
     * @throws IllegalArgumentException if it could escape the directory
     */
    public FileLocation child(String name) {
        String remote = RemoteDirectory.child(path, name);
        if (target != null) return new FileLocation(target, remote);
        Path component = Path.of(name);
        if (component.getRoot() != null || component.getNameCount() != 1 || !component.toString().equals(name))
            throw new IllegalArgumentException("Invalid local filename: " + name);
        return new FileLocation(null, Path.of(path).resolve(component).toString());
    }

    /**
     * Returns a display name for transfers.
     * @return final path component
     * @throws IllegalArgumentException for filesystem roots
     */
    public String name() {
        if (parent().equals(this)) throw new IllegalArgumentException("Cannot transfer a filesystem root");
        return target == null ? Path.of(path).getFileName().toString() : path.substring(path.lastIndexOf('/') + 1);
    }

    /**
     * Navigates up one directory.
     * @return parent or this root
     */
    public FileLocation parent() {
        if (target != null) return new FileLocation(target, RemoteDirectory.parent(path));
        var parent = Path.of(path).getParent();
        return parent == null ? this : new FileLocation(null, parent.toString());
    }
}
