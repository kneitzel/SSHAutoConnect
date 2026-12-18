package de.kneitzel.runtime;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;

/** Lists remote directories and stages each file before publishing its destination. */
final class SftpFiles {
    /** Authenticated SSH session shared with commands and forwarding. */
    private final Session session;

    /** Channels associated with each concurrently active batch. */
    private final java.util.Set<ActiveCopy> active = ConcurrentHashMap.newKeySet();
    /** Separates listing cancellation from the transfer queue and other views. */
    private final Map<AtomicBoolean, ChannelSftp> listings = new ConcurrentHashMap<>();

    /**
     * Creates file operations on an authenticated session.
     *
     * @param session authenticated SSH session
     */
    SftpFiles(Session session) {
        this.session = session;
    }

    /**
     * Lists a canonical remote directory with a separate SFTP channel.
     *
     * @param path requested remote directory, or null for the login directory
     * @param cancel cancellation identity and signal for this listing
     * @return directory path and entries
     * @throws Exception if the directory cannot be read
     */
    RemoteDirectory list(String path, AtomicBoolean cancel) throws Exception {
        checkCancelled(cancel);
        ChannelSftp channel = (ChannelSftp) session.openChannel("sftp");
        listings.put(cancel, channel);
        try {
            checkCancelled(cancel);
            channel.connect(15000);
            checkCancelled(cancel);
            String directory = path == null ? channel.pwd() : channel.realpath(path);
            if (!channel.stat(literal(directory)).isDir())
                throw new IOException("Not a remote directory: " + directory);
            List<FileEntry> entries = new ArrayList<>();
            channel.ls(
                    literal(directory),
                    entry -> {
                        String name = entry.getFilename();
                        SftpATTRS attrs = entry.getAttrs();
                        if (!name.equals(".") && !name.equals(".."))
                            entries.add(
                                    new FileEntry(
                                            name, attrs.isDir(), attrs.isReg(), attrs.getSize(),
                                            java.time.Instant.ofEpochSecond(Integer.toUnsignedLong(attrs.getMTime()))));
                        return cancel.get() ? ChannelSftp.LsEntrySelector.BREAK
                                : ChannelSftp.LsEntrySelector.CONTINUE;
                    });
            checkCancelled(cancel);
            return new RemoteDirectory(directory, entries);
        } finally {
            listings.remove(cancel);
            channel.disconnect();
        }
    }

    /**
     * Disconnects a particular listing's channel, including a blocked read.
     * @param cancel cancellation identity for the listing
     */
    void cancelListing(AtomicBoolean cancel) {
        ChannelSftp channel = listings.get(cancel);
        if (channel != null) channel.disconnect();
    }

    /**
     * Stages and publishes one regular file on the active SFTP channel.
     *
     * @param file local and remote addresses and transfer direction
     * @param cancel cancellation identity and signal for the batch
     * @param progress copy progress observer
     * @param overwrite obtains approval for replacing an existing file
     * @return true if published, false if the user declined
     * @throws Exception if the transfer fails or cannot be confirmed
     */
    boolean transfer(
            FileTransfer file,
            AtomicBoolean cancel,
            DoubleConsumer progress,
            BooleanSupplier overwrite)
            throws Exception {
        checkCancelled(cancel);
        ChannelSftp channel = (ChannelSftp) session.openChannel("sftp");
        ActiveCopy copy = new ActiveCopy(cancel, channel);
        active.add(copy);
        try {
            checkCancelled(cancel);
            channel.connect(15000);
            String remote = file.remote();
            if (!remote.startsWith("/")) {
                String home = channel.pwd();
                remote = home + (home.endsWith("/") ? "" : "/") + remote;
            }
            Path local = file.local().toAbsolutePath();
            return file.upload()
                    ? upload(channel, local, remote, cancel, progress, overwrite)
                    : download(channel, local, remote, cancel, progress, overwrite);
        } finally {
            active.remove(copy);
            channel.disconnect();
        }
    }

    /**
     * Disconnects the SFTP channel for the specified batch.
     *
     * @param token batch cancellation identity, or null for all active operations
     */
    void cancel(AtomicBoolean token) {
        for (ActiveCopy copy : active)
            if (token == null || copy.token() == token) copy.channel().disconnect();
    }

    /**
     * Copies the local source to a temporary file beside the remote destination.
     *
     * @param channel channel carrying the upload
     * @param local regular local source
     * @param remote remote destination
     * @param cancel cancellation signal
     * @param progress upload progress observer
     * @param overwrite obtains approval for replacing an existing file
     * @return true if published, false if skipped
     * @throws Exception if the upload or cleanup fails
     */
    private boolean upload(
            ChannelSftp channel,
            Path local,
            String remote,
            AtomicBoolean cancel,
            DoubleConsumer progress,
            BooleanSupplier overwrite)
            throws Exception {
        BasicFileAttributes source =
                Files.readAttributes(local, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        requireRegular(source.isRegularFile(), local.toString());
        try (InputStream input = Files.newInputStream(local, LinkOption.NOFOLLOW_LINKS)) {
            return publishStream(channel, input, source.size(), remote, cancel, progress, overwrite);
        }
    }

    /**
     * Stages a local or relayed stream before publishing it on this connection.
     * @param channel destination channel
     * @param input source owned by the caller
     * @param size expected source length
     * @param remote absolute destination
     * @param cancel batch signal
     * @param progress byte progress
     * @param overwrite approval for an existing file
     * @return whether the file was published
     * @throws Exception on transfer, publication or cleanup failure
     */
    boolean publishStream(ChannelSftp channel, InputStream input, long size, String remote,
                          AtomicBoolean cancel, DoubleConsumer progress, BooleanSupplier overwrite) throws Exception {
        String stage =
                RemoteDirectory.child(
                        RemoteDirectory.parent(remote),
                        ".sshautoconnect-" + UUID.randomUUID() + ".part");
        Exception failure = null;
        Publication publication = null;
        try {
            try (OutputStream output = channel.put(literal(stage))) {
                copy(input, output, size, cancel, progress);
            }
            publication = publishRemote(channel, stage, remote, cancel, overwrite);
            return publication != Publication.SKIPPED;
        } catch (Exception e) {
            failure = e;
            throw e;
        } finally {
            try {
                if (publication != Publication.RENAMED) removeRemoteStage(channel, stage);
            } catch (Exception cleanup) {
                String detail = "Could not remove remote temporary file " + stage;
                if (failure instanceof PublicationUnconfirmed)
                    throw new PublicationUnconfirmed(failure.getMessage() + ". " + detail, failure);
                String outcome =
                        publication == Publication.LINKED
                                ? "Upload published. "
                                : failure == null ? "" : failure.getMessage() + ". ";
                throw new IOException(outcome + detail, failure == null ? cleanup : failure);
            }
        }
    }

    /**
     * Publishes a complete remote file using the server’s safe rename or link operation.
     *
     * @param channel channel issuing the SFTP requests
     * @param stage fully uploaded temporary path
     * @param destination final remote path
     * @param cancel cancellation signal
     * @param overwrite obtains approval for replacing an existing file
     * @return confirmed publication method or skip
     * @throws Exception if publication fails or the server response is lost
     */
    private static Publication publishRemote(
            ChannelSftp channel,
            String stage,
            String destination,
            AtomicBoolean cancel,
            BooleanSupplier overwrite)
            throws Exception {
        boolean replace = "1".equals(channel.getExtension("posix-rename@openssh.com"));
        boolean link = "1".equals(channel.getExtension("hardlink@openssh.com"));
        String source = literal(stage);
        String target = literal(destination);
        while (true) {
            checkCancelled(cancel);
            SftpATTRS existing = remoteAttributes(channel, target);
            if (existing != null) {
                requireRegular(existing.isReg(), destination);
                if (!overwrite.getAsBoolean()) {
                    checkCancelled(cancel);
                    return Publication.SKIPPED;
                }
                checkCancelled(cancel);
                if (!sameRemoteFile(existing, remoteAttributes(channel, target))) continue;
                if (!replace)
                    throw new IOException("The SFTP server cannot safely replace " + destination);
            } else if (replace && !link) {
                throw new IOException(
                        "The SFTP server cannot safely create "
                                + destination
                                + " without overwriting a file");
            }
            checkCancelled(cancel);
            try {
                if (existing == null && link) {
                    channel.hardlink(source, target);
                    return Publication.LINKED;
                }
                channel.rename(source, target);
                return Publication.RENAMED;
            } catch (SftpException e) {
                if (!channel.isConnected() || e.getCause() instanceof IOException)
                    throw new PublicationUnconfirmed(
                            "Upload publication unconfirmed for "
                                    + destination
                                    + ". Refresh before retrying",
                            e);
                if (existing == null && remoteAttributes(channel, target) != null) continue;
                throw e;
            }
        }
    }

    /**
     * Copies the remote source to a temporary file beside the local destination.
     *
     * @param channel channel carrying the download
     * @param local local destination
     * @param remote regular remote source
     * @param cancel cancellation signal
     * @param progress download progress observer
     * @param overwrite obtains approval for replacing an existing file
     * @return true if published, false if skipped
     * @throws Exception if the download or cleanup fails
     */
    private static boolean download(
            ChannelSftp channel,
            Path local,
            String remote,
            AtomicBoolean cancel,
            DoubleConsumer progress,
            BooleanSupplier overwrite)
            throws Exception {
        SftpATTRS source = channel.lstat(literal(remote));
        requireRegular(source.isReg(), remote);
        Path stage = Files.createTempFile(local.getParent(), ".ssh-download-", ".tmp");
        Exception failure = null;
        try {
            try (InputStream input = channel.get(literal(remote));
                    OutputStream output = Files.newOutputStream(stage)) {
                copy(input, output, source.getSize(), cancel, progress);
            }
            return publishLocal(stage, local, cancel, overwrite);
        } catch (Exception e) {
            failure = e;
            throw e;
        } finally {
            try {
                Files.deleteIfExists(stage);
            } catch (IOException cleanup) {
                String outcome = failure == null ? "" : failure.getMessage() + ". ";
                throw new IOException(
                        outcome + "Could not remove local temporary file " + stage,
                        failure == null ? cleanup : failure);
            }
        }
    }

    /**
     * Publishes a complete local file without replacing a destination that was not approved.
     *
     * @param stage fully downloaded temporary file
     * @param destination final local path
     * @param cancel cancellation signal
     * @param overwrite obtains approval for replacing an existing file
     * @return true if published, false if skipped
     * @throws IOException if a local filesystem operation fails
     */
    static boolean publishLocal(
            Path stage, Path destination, AtomicBoolean cancel, BooleanSupplier overwrite)
            throws IOException {
        while (true) {
            checkCancelled(cancel);
            BasicFileAttributes existing = localAttributes(destination);
            if (existing == null) {
                try {
                    publishNewLocalFile(stage, destination, cancel);
                    return true;
                } catch (FileAlreadyExistsException e) {
                    continue;
                }
            }
            requireRegular(existing.isRegularFile(), destination.toString());
            if (!overwrite.getAsBoolean()) {
                checkCancelled(cancel);
                return false;
            }
            checkCancelled(cancel);
            if (!sameLocalFile(existing, localAttributes(destination))) continue;
            checkCancelled(cancel);
            Files.move(
                    stage,
                    destination,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            return true;
        }
    }

    /**
     * Publishes the staged download by link when available, or by exclusive creation and local copy.
     * @param stage complete download in the destination directory
     * @param destination new local filename
     * @param cancel cancellation signal
     * @throws IOException if the destination exists or the publication fails
     */
    private static void publishNewLocalFile(Path stage, Path destination, AtomicBoolean cancel)
            throws IOException {
        try {
            Files.createLink(destination, stage);
        } catch (FileAlreadyExistsException e) {
            throw e;
        } catch (IOException | UnsupportedOperationException linkFailure) {
            try {
                copyToNewLocalFile(stage, destination, cancel);
            } catch (IOException | RuntimeException copyFailure) {
                copyFailure.addSuppressed(linkFailure);
                throw copyFailure;
            }
        }
    }

    /**
     * Copies an already downloaded file on filesystems without hard links.
     * Opens the final path exclusively so a concurrent file creation cannot be overwritten.
     * @param stage complete download in the destination directory
     * @param destination new local filename
     * @param cancel cancellation signal
     * @throws IOException if the local copy or cleanup fails
     */
    static void copyToNewLocalFile(Path stage, Path destination, AtomicBoolean cancel)
            throws IOException {
        checkCancelled(cancel);
        long size = Files.size(stage);
        boolean created = false;
        Object key = null;
        try (InputStream input = Files.newInputStream(stage)) {
            try (OutputStream output = Files.newOutputStream(
                    destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                created = true;
                BasicFileAttributes attributes = localAttributes(destination);
                if (attributes == null)
                    throw new IOException("Local destination disappeared: " + destination);
                key = attributes.fileKey();
                long remaining = size;
                if (size > 0) {
                    int firstByte = input.read();
                    if (firstByte < 0) throw new IOException("Source size changed during transfer");
                    output.write(firstByte);
                    // FAT-family filesystems may assign the file key when the first block is allocated.
                    BasicFileAttributes allocated = localAttributes(destination);
                    if (allocated == null || !allocated.isRegularFile() || allocated.size() != 1
                            || !attributes.creationTime().equals(allocated.creationTime()))
                        throw new IOException("Local destination changed during publication: " + destination);
                    key = allocated.fileKey();
                    remaining--;
                }
                copy(input, output, remaining, cancel, ignored -> {});
            }
            BasicFileAttributes published = localAttributes(destination);
            if (published == null || !published.isRegularFile() || published.size() != size
                    || (key != null && !key.equals(published.fileKey())))
                throw new IOException("Local destination changed during publication: " + destination);
        } catch (IOException | RuntimeException failure) {
            if (created) {
                try {
                    BasicFileAttributes current = localAttributes(destination);
                    if (current != null) {
                        if (key == null)
                            throw new IOException("Could not verify the incomplete local file's identity");
                        if (key.equals(current.fileKey())) Files.deleteIfExists(destination);
                    }
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                    throw new IOException("An incomplete local file may remain at " + destination, failure);
                }
            }
            throw failure;
        }
    }

    /**
     * Removes the upload stage, reopening a channel if cancellation interrupted the first.
     *
     * @param transfer original SFTP channel
     * @param stage path of the temporary file
     * @throws Exception if removal cannot be confirmed
     */
    private void removeRemoteStage(ChannelSftp transfer, String stage) throws Exception {
        if (transfer.isConnected()) {
            try {
                removeStage(transfer, stage);
                return;
            } catch (SftpException e) {
                if (transfer.isConnected()) throw e;
            }
        }
        ChannelSftp cleanup = open();
        try {
            removeStage(cleanup, stage);
        } finally {
            cleanup.disconnect();
        }
    }

    /**
     * Removes a staging file if it still exists.
     *
     * @param channel channel to use for removal
     * @param stage remote path to delete
     * @throws SftpException if the server could not remove the file
     */
    private static void removeStage(ChannelSftp channel, String stage) throws SftpException {
        try {
            channel.rm(literal(stage));
        } catch (SftpException e) {
            if (e.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw e;
        }
    }

    /**
     * Opens an independent SFTP channel.
     *
     * @return connected channel, owned by the caller
     * @throws Exception if SFTP cannot start
     */
    private ChannelSftp open() throws Exception {
        ChannelSftp channel = (ChannelSftp) session.openChannel("sftp");
        try {
            channel.connect(15000);
            return channel;
        } catch (Exception e) {
            channel.disconnect();
            throw e;
        }
    }

    /**
     * Reads a remote destination without following its final symbolic link.
     *
     * @param channel SFTP channel
     * @param path escaped remote path
     * @return destination attributes, or null if absent
     * @throws SftpException if remote attributes cannot be read
     */
    static SftpATTRS remoteAttributes(ChannelSftp channel, String path)
            throws SftpException {
        try {
            return channel.lstat(path);
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return null;
            throw e;
        }
    }

    /**
     * Reads a local destination without following its final symbolic link.
     *
     * @param path local path
     * @return destination attributes, or null if absent
     * @throws IOException if local attributes cannot be read
     */
    static BasicFileAttributes localAttributes(Path path) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    /**
     * Compares the destination metadata that SFTP exposes across overwrite approval.
     *
     * @param first attributes before approval
     * @param second attributes re-read after approval, or null if absent
     * @return whether the reported attributes still match
     */
    private static boolean sameRemoteFile(SftpATTRS first, SftpATTRS second) {
        // SFTP v3 exposes timestamps only to the second and supplies no file identity.
        return second != null
                && first.getPermissions() == second.getPermissions()
                && first.getSize() == second.getSize()
                && first.getMTime() == second.getMTime()
                && first.getUId() == second.getUId()
                && first.getGId() == second.getGId();
    }

    /**
     * Checks that an approved local destination still matches the previously observed file.
     *
     * @param first attributes before approval
     * @param second attributes re-read after approval, or null if absent
     * @return whether the available identity and metadata match
     */
    private static boolean sameLocalFile(BasicFileAttributes first, BasicFileAttributes second) {
        return second != null
                && second.isRegularFile()
                && Objects.equals(first.fileKey(), second.fileKey())
                && first.size() == second.size()
                && first.lastModifiedTime().equals(second.lastModifiedTime());
    }

    /**
     * Streams file bytes and validates the expected length before publication.
     *
     * @param input opened source stream
     * @param output opened staging stream
     * @param size expected source size
     * @param cancel cancellation signal
     * @param progress receives increasing fractions up to publication
     * @throws IOException if the copy failed or the source size changed
     */
    static void copy(
            InputStream input,
            OutputStream output,
            long size,
            AtomicBoolean cancel,
            DoubleConsumer progress)
            throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int percent = 0;
        long copied = 0;
        while (true) {
            checkCancelled(cancel);
            int count = input.read(buffer);
            if (count < 0) break;
            checkCancelled(cancel);
            output.write(buffer, 0, count);
            copied += count;
            int next = size > 0 ? (int) Math.min(99, 100d * copied / size) : 0;
            if (next > percent) {
                percent = next;
                progress.accept(percent / 100d);
            }
        }
        checkCancelled(cancel);
        if (copied != size) throw new IOException("Source size changed during transfer");
    }

    /**
     * Rejects entries that are unsuitable for a file transfer.
     *
     * @param regular whether the attributes identify a regular file
     * @param path path displayed in the error
     * @throws IOException if the entry is a directory, symbolic link or special file
     */
    private static void requireRegular(boolean regular, String path) throws IOException {
        if (!regular) throw new IOException("Only regular files can be transferred: " + path);
    }

    /**
     * Stops the copy or publication when cancellation was requested.
     *
     * @param cancel cancellation signal
     * @throws CancellationException if the batch was cancelled or the worker interrupted
     */
    private static void checkCancelled(AtomicBoolean cancel) {
        if (cancel.get() || Thread.currentThread().isInterrupted())
            throw new CancellationException("Transfer cancelled");
    }

    /**
     * Quotes JSch's SFTP glob characters so that a path is interpreted literally.
     *
     * @param path raw SFTP path
     * @return path escaped for JSch glob-aware operations
     */
    static String literal(String path) {
        return path.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?");
    }

    /**
     * Recognizes two authenticated routes to the same server and account.
     * @param other destination session
     * @return whether absolute paths should be checked as aliases
     */
    boolean sameAccount(SftpFiles other) {
        return other != null && (other == this || session.getUserName().equals(other.session.getUserName())
                && session.getHostKey().getKey().equals(other.session.getHostKey().getKey()));
    }

    /**
     * Opens a cancellable channel for one recursive operation step.
     * @param token batch cancellation identity
     * @return connected channel to release with releaseChannel
     * @throws Exception on cancellation or connection failure
     */
    ChannelSftp acquireChannel(AtomicBoolean token) throws Exception {
        checkCancelled(token);
        var channel = open();
        active.add(new ActiveCopy(token, channel));
        if (token.get()) {
            releaseChannel(token, channel);
            throw new CancellationException();
        }
        return channel;
    }

    /**
     * Releases a channel without affecting siblings.
     * @param token batch cancellation identity
     * @param channel owned channel
     */
    void releaseChannel(AtomicBoolean token, ChannelSftp channel) {
        active.remove(new ActiveCopy(token, channel));
        channel.disconnect();
    }

    /** Outcome of publishing a remote staging file. */
    private enum Publication {
        /** The operator refused the overwrite. */
        SKIPPED,
        /** The destination is linked and staging must still be removed. */
        LINKED,
        /** Renaming consumed the staging file. */
        RENAMED
    }

    /** A publication request was sent but no server confirmation was received. */
    static final class PublicationUnconfirmed extends IOException {
        /**
         * Records that the server might have applied the publication.
         * @param message destination and recovery detail
         * @param cause transport failure that interrupted confirmation
         */
        PublicationUnconfirmed(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Identifies which batch can interrupt the active transfer channel.
     *
     * @param token cancellation identity for that batch
     * @param channel open transfer channel
     */
    private record ActiveCopy(AtomicBoolean token, ChannelSftp channel) {}
}
