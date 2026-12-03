package de.kneitzel.ui;

import com.techsenger.jeditermfx.core.TtyConnector;
import com.techsenger.jeditermfx.core.util.TermSize;
import de.kneitzel.runtime.SshShell;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bridges JediTermFX's terminal I/O to an independently owned SSH shell. */
final class SshTtyConnector implements TtyConnector {
    /** Interactive shell used by this terminal. */
    private final SshShell shell;
    /** Preserves UTF-8 characters split across SSH packets. */
    private final InputStreamReader reader;
    /** Display name for the terminal's I/O worker. */
    private final String name;
    /** Makes disposal safe when the tab close and emulator exit race. */
    private final AtomicBoolean closed = new AtomicBoolean();
    /** Last read error, if the transport failed while reading. */
    private volatile IOException readFailure;

    /**
     * Adapts the streams of an already authenticated shell.
     *
     * @param shell shell owned by this connector
     * @param name display name for JediTermFX
     */
    SshTtyConnector(SshShell shell, String name) {
        this.shell = shell;
        this.name = name;
        reader = new InputStreamReader(shell.output(), StandardCharsets.UTF_8);
    }

    @Override
    public int read(char[] buffer, int offset, int length) throws IOException {
        try {
            return reader.read(buffer, offset, length);
        } catch (IOException e) {
            readFailure = e;
            throw e;
        }
    }

    @Override
    public void write(byte[] bytes) throws IOException {
        shell.input().write(bytes);
        shell.input().flush();
    }

    @Override
    public void write(String text) throws IOException {
        write(text.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public boolean isConnected() {
        return !closed.get() && shell.connected();
    }

    @Override
    public boolean ready() throws IOException {
        return reader.ready();
    }

    @Override
    public int waitFor() throws InterruptedException {
        while (isConnected()) Thread.sleep(25);
        return shell.exitStatus();
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public void resize(TermSize size) {
        if (isConnected()) shell.resize(size.getColumns(), size.getRows());
    }

    /**
     * Distinguishes shell exit from transport loss or an I/O failure.
     * @return user-facing outcome after the terminal's read loop has stopped
     */
    String endMessage() {
        if (!shell.transportConnected()) return "SSH connection lost";
        if (readFailure != null) return "Terminal input/output failed: " + Fx.message(readFailure);
        int exit = shell.exitStatus();
        return exit >= 0 ? "Shell exited (" + exit + ")" : "Shell closed";
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) shell.close();
    }
}
