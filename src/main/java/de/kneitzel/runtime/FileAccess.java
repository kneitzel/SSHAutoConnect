package de.kneitzel.runtime;

import com.jcraft.jsch.ChannelSftp;

import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

import static de.kneitzel.runtime.SftpFiles.*;

/** One local or SFTP address and its private channel for the duration of one queue step. */
final class FileAccess implements AutoCloseable {
    /** Address captured by the request. */
    private final FileLocation location;
    /** Remote operations, absent locally. */
    private final SftpFiles server;
    /** Private channel for this step, absent locally. */
    private final ChannelSftp channel;
    /** Local address, absent remotely. */
    private final Path local;
    /** Escaped path for JSch glob-aware operations. */
    private final String remote;
    /** Batch cancellation identity. */
    private final AtomicBoolean token;

    /**
     * Acquires resources for one step.
     * @param location captured path
     * @param server captured session or null locally
     * @param token batch signal
     * @throws Exception on cancellation or channel setup failure
     */
    FileAccess(FileLocation location, SftpFiles server, AtomicBoolean token) throws Exception {
        this.location = location;
        this.server = server;
        this.token = token;
        local = server == null ? Path.of(location.path()) : null;
        remote = literal(location.path());
        channel = server == null ? null : server.acquireChannel(token);
    }

    /**
     * Reads attributes without following the last link.
     * @return snapshot or null for a missing entry
     * @throws Exception on access failure
     */
    FileOperations.Info info() throws Exception {
        if (local != null) {
            var a = localAttributes(local);
            return a == null ? null : new FileOperations.Info(a.isDirectory(), a.isRegularFile(),
                    a.size(), a.lastModifiedTime().toInstant(), a.fileKey());
        }
        var a = remoteAttributes(channel, remote);
        return a == null ? null : new FileOperations.Info(a.isDir(), a.isReg(), a.getSize(),
                Instant.ofEpochSecond(Integer.toUnsignedLong(a.getMTime())), a.getPermissions());
    }

    /**
     * Detects self and recursive destinations using canonical directories.
     * @param to destination access
     * @throws Exception on an unsafe or inaccessible path
     */
    void checkDestination(FileAccess to) throws Exception {
        var destination = to.location;
        if (server == null ? to.server != null : !server.sameAccount(to.server)) return;
        if (local != null) {
            Path target = Path.of(destination.path());
            Path source = local.toRealPath();
            for (Path parent = target.getParent().toRealPath(); parent != null; parent = parent.getParent())
                if (Files.isSameFile(source, parent)) throw new IOException("Destination inside source");
            if (Files.exists(target) && Files.isSameFile(source, target)) throw new IOException("Same file");
        } else {
            String source = channel.realpath(location.path());
            String target = RemoteDirectory.child(to.channel.realpath(destination.parent().path()), destination.name());
            if (target.equals(source) || target.startsWith(source + "/"))
                throw new IOException("Destination is the source or inside it");
        }
    }

    /**
     * Retains local metadata when moving to an unused name on the same volume.
     * @param to destination access
     * @return whether the native move completed
     * @throws IOException on an unexpected filesystem error
     */
    boolean moveLocal(FileAccess to) throws IOException {
        if (local == null || to.local == null || Files.exists(to.local, LinkOption.NOFOLLOW_LINKS)
                || !Files.getFileStore(local).equals(Files.getFileStore(to.local.getParent()))) return false;
        if (token.get()) throw new CancellationException();
        try {
            Files.move(local, to.local);
            return true;
        } catch (FileAlreadyExistsException race) {
            return false;
        }
    }

    /**
     * Checks previously scanned ancestors before using a queued child address.
     * @param directories scanned directory snapshots
     * @throws Exception if a directory was replaced, removed or changed to a link
     */
    void verifyParents(Map<FileLocation, FileOperations.Info> directories) throws Exception {
        FileLocation parent = location.parent();
        while (directories.containsKey(parent)) {
            var known = directories.get(parent);
            if (local != null) {
                var attrs = localAttributes(Path.of(parent.path()));
                if (attrs == null || !attrs.isDirectory() || !Objects.equals(known.identity(), attrs.fileKey()))
                    throw new IOException("Directory changed: " + parent.path());
            } else if (!channel.lstat(literal(parent.path())).isDir()) {
                throw new IOException("Directory changed: " + parent.path());
            }
            if (parent.equals(parent.parent())) break;
            parent = parent.parent();
        }
    }

    /**
     * Enumerates a single level without scheduling child reads as interactive work.
     * @return exact child names
     * @throws Exception if enumeration fails
     */
    List<String> children() throws Exception {
        List<String> result = new ArrayList<>();
        if (local != null) {
            try (var stream = Files.newDirectoryStream(local)) {
                for (Path path : stream) {
                    if (token.get()) throw new CancellationException();
                    result.add(path.getFileName().toString());
                }
            }
        } else {
            channel.ls(remote, entry -> {
                String name = entry.getFilename();
                if (!name.equals(".") && !name.equals("..")) result.add(name);
                return token.get() ? ChannelSftp.LsEntrySelector.BREAK : ChannelSftp.LsEntrySelector.CONTINUE;
            });
        }
        return result;
    }

    /**
     * Creates or merges a destination directory.
     * @throws Exception if a different entry already exists or creation fails
     */
    void ensureDirectory() throws Exception {
        var existing = info();
        if (existing != null) {
            if (!existing.directory()) throw new IOException("Expected directory at " + location.path());
        } else if (local != null) Files.createDirectory(local);
        else channel.mkdir(location.path());
    }

    /**
     * Opens a regular source.
     * @return input stream owned by the caller
     * @throws Exception if the source cannot be opened
     */
    InputStream read() throws Exception {
        return local == null ? channel.get(remote) : Files.newInputStream(local, LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * Uses the existing staging and approval rules for every destination.
     * @param input opened source
     * @param size expected length
     * @param progress queue progress callback
     * @param overwrite per-conflict decision
     * @return whether the file was published
     * @throws Exception if transfer or cleanup failed
     */
    boolean write(InputStream input, long size, DoubleConsumer progress, BooleanSupplier overwrite) throws Exception {
        if (server != null) return server.publishStream(channel, input, size, location.path(), token, progress, overwrite);
        var stage = Files.createTempFile(local.getParent(), ".ssh-copy-", ".part");
        try {
            try (var output = Files.newOutputStream(stage)) {
                copy(input, output, size, token, progress);
            }
            return publishLocal(stage, local, token, overwrite);
        } finally {
            Files.deleteIfExists(stage);
        }
    }

    /**
     * Removes only an unchanged file or an empty directory.
     * @param expected source snapshot
     * @throws Exception if the source changed or removal failed
     */
    void remove(FileOperations.Info expected) throws Exception {
        var actual = info();
        if (expected.directory() ? actual == null || !actual.directory()
                || !Objects.equals(expected.identity(), actual.identity()) : !expected.equals(actual))
            throw new IOException("Source changed, retained " + location.path());
        if (token.get()) throw new CancellationException();
        if (local != null) Files.delete(local);
        else if (expected.directory()) channel.rmdir(remote);
        else channel.rm(remote);
    }

    @Override public void close() {
        if (server != null) server.releaseChannel(token, channel);
    }
}
