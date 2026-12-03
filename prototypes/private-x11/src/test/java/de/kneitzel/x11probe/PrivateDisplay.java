package de.kneitzel.x11probe;

import de.neitzel.weirdx.core.Setup;
import de.neitzel.weirdx.helper.DisplayHelper;
import java.io.*;
import java.nio.*;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.connection.channel.Channel;
import net.schmizz.sshj.connection.channel.OpenFailException;
import net.schmizz.sshj.connection.channel.direct.Session;

/** One headless proof display owned by one dedicated, authenticated transport. */
final class PrivateDisplay implements AutoCloseable {
    private final byte[] proxy = new byte[16];
    private final byte[] local = new byte[16];
    private final Process helper;
    private final DataOutputStream toHelper;
    private final DataInputStream fromHelper;
    private final AtomicBoolean busy = new AtomicBoolean();
    final AtomicInteger rejected = new AtomicInteger();
    private volatile boolean granted;

    /** Starts a pipe-only helper with a fresh local authority. */
    PrivateDisplay() throws Exception {
        var random = new SecureRandom();
        random.nextBytes(proxy);
        random.nextBytes(local);
        String cp = jar(Setup.class) + File.pathSeparator + jar(DisplayHelper.class);
        var launcher = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx32m", "-cp", cp, DisplayHelper.class.getName());
        launcher.environment().clear();
        helper = launcher.redirectError(ProcessBuilder.Redirect.INHERIT).start();
        toHelper = new DataOutputStream(helper.getOutputStream());
        fromHelper = new DataInputStream(helper.getInputStream());
        toHelper.write(local);
        toHelper.flush();
    }

    /** Resolves only the two verified build artifacts into the child classpath. */
    private static String jar(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    /** Installs this connection's listener before asking sshd to establish forwarding. */
    void negotiate(SSHClient ssh, Session session) throws IOException {
        ssh.registerX11Forwarder(this::handle);
        session.reqX11Forwarding("MIT-MAGIC-COOKIE-1", HexFormat.of().formatHex(proxy), 0);
        granted = true;
    }

    /** SSHJ invokes the listener on a separate thread. One active X client is sufficient for the fixture. */
    private void handle(Channel.Forwarded channel) throws IOException {
        if (!granted || !busy.compareAndSet(false, true)) {
            channel.reject(OpenFailException.Reason.ADMINISTRATIVELY_PROHIBITED, "Display unavailable");
            return;
        }
        try {
            channel.confirm();
            var in = new DataInputStream(channel.getInputStream());
            byte[] setup;
            try {
                setup = Setup.authorize(in, proxy, local);
            } catch (IOException invalidSetup) {
                rejected.incrementAndGet();
                return;
            }
            var order = Setup.order(setup[0]);
            try {
                exchange(setup, channel.getOutputStream());
            } finally {
                Arrays.fill(setup, (byte) 0);
            }
            while (granted) {
                int opcode = in.read();
                if (opcode < 0) break;
                byte[] header = new byte[4];
                header[0] = (byte) opcode;
                in.readFully(header, 1, 3);
                int size = 4 * Short.toUnsignedInt(ByteBuffer.wrap(header).order(order).getShort(2));
                if (size < 4) throw new IOException("Invalid request length");
                byte[] request = Arrays.copyOf(header, size);
                in.readFully(request, 4, size - 4);
                exchange(request, channel.getOutputStream());
            }
        } finally {
            try {
                toHelper.writeInt(0);
                toHelper.flush();
            } finally {
                busy.set(false);
                channel.close();
            }
        }
    }

    /** Exchanges one bounded IPC frame and drains its complete response before the next request. */
    private void exchange(byte[] frame, OutputStream out) throws IOException {
        toHelper.writeInt(frame.length);
        toHelper.write(frame);
        toHelper.flush();
        int size = fromHelper.readInt();
        if (size < 0 || size > 65536) throw new IOException("Invalid helper reply");
        byte[] response = new byte[size];
        fromHelper.readFully(response);
        out.write(response);
        out.flush();
    }

    /** OS process identity for end-to-end listener and shutdown checks. */
    long pid() { return helper.pid(); }

    /** Revokes admission and reaps this helper. The caller also tears down its SSH transport. */
    @Override public void close() throws Exception {
        granted = false;
        try {
            toHelper.close();
            if (!helper.waitFor(2, TimeUnit.SECONDS)) {
                helper.destroyForcibly();
                if (!helper.waitFor(3, TimeUnit.SECONDS)) throw new IOException("Helper still alive");
            }
        } finally {
            fromHelper.close();
            Arrays.fill(proxy, (byte) 0);
            Arrays.fill(local, (byte) 0);
        }
    }
}
