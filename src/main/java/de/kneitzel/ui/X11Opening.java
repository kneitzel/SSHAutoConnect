package de.kneitzel.ui;

import de.kneitzel.SshConfig;
import de.kneitzel.runtime.PrivateX11Shell;
import de.kneitzel.runtime.SshShell;
import de.kneitzel.runtime.X11Terminal;
import de.kneitzel.runtime.X11Keyboard;
import de.kneitzel.security.Credentials;

import javafx.application.Platform;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/** Owns the background methods and any credential prompt while an X11 tab is opening. */
public final class X11Opening implements SshTerminalView.ShellOpener, PrivateX11Shell.Login {
    /** Detached settings captured when the tab was requested. */
    private final SshConfig settings;

    /** Detached keyboard settings for an integrated display. */
    private final X11Keyboard keyboard;

    /** Resolves previously retained credentials on the worker. */
    private final Callable<Credentials> saved;

    /** Window owning the credential prompt. */
    private final Window owner;

    /** Tracks opening through completion so late results can be closed by the view. */
    private final CompletableFuture<SshShell> result = new CompletableFuture<>();

    /** Worker performing the probe, network login and forwarding negotiation. */
    private Thread worker;

    /** Current credential dialog, used only on the FX thread. */
    private Dialog<Credentials> prompt;

    /** Action that retires the transport when opening is cancelled. */
    private Runnable abort;

    /** Visible to the worker before it publishes dialogs or opens resources. */
    private volatile boolean cancelled;

    /**
     * Captures the tab snapshot and credential source.
     * @param settings detached SSH and X11 settings
     * @param saved resolves previously retained credentials on demand
     * @param owner native window owning any credential dialog
     * @param keyboard per-session settings for an integrated display
     */
    public X11Opening(SshConfig settings, Callable<Credentials> saved, Window owner, X11Keyboard keyboard) {
        this.settings = settings;
        this.saved = saved;
        this.owner = owner;
        this.keyboard = keyboard;
    }

    @Override
    public CompletableFuture<SshShell> open(int columns, int rows) {
        worker =
                Thread.ofVirtual()
                        .name("X11 terminal opening")
                        .start(
                                () -> {
                                    try {
                                        checkCancelled();
                                        result.complete(
                                                X11Terminal.openSelected(
                                                        settings, columns, rows, this, keyboard));
                                    } catch (Exception failure) {
                                        result.completeExceptionally(failure);
                                    }
                                });
        return result;
    }

    @Override
    public void cancel() {
        Runnable action;
        synchronized (this) {
            if (cancelled || result.isDone()) return;
            cancelled = true;
            action = abort;
        }
        if (prompt != null) prompt.close();
        if (worker != null) worker.interrupt();
        if (action != null) Thread.startVirtualThread(action);
    }

    @Override
    public synchronized void cancelWith(Runnable action) {
        if (cancelled) throw new java.util.concurrent.CancellationException("X11 login cancelled");
        abort = action;
    }

    @Override
    public Credentials credentials(boolean ask) throws IOException, InterruptedException {
        checkCancelled();
        if (!ask) {
            try {
                return saved.call();
            } catch (InterruptedException stopped) {
                throw stopped;
            } catch (Exception unavailable) {
                return null;
            }
        }
        var decision = new CompletableFuture<Credentials>();
        Platform.runLater(() -> showPrompt(decision));
        try {
            Credentials entered = decision.get();
            if (entered == null) throw new IOException("SSH authentication cancelled");
            return entered;
        } catch (ExecutionException unavailable) {
            throw new IOException("Could not request SSH credentials", unavailable.getCause());
        }
    }

    /** Opens the cancellable login prompt for this view without blocking the application thread. */
    private void showPrompt(CompletableFuture<Credentials> decision) {
        if (cancelled) {
            decision.complete(null);
            return;
        }
        Dialog<Credentials> dialog = new Dialog<>();
        prompt = dialog;
        dialog.initOwner(owner);
        dialog.initModality(javafx.stage.Modality.NONE);
        dialog.setTitle("Authenticate " + settings.getName() + " · WeirdX");
        PasswordField password = new PasswordField(), passphrase = new PasswordField();
        dialog.getDialogPane()
                .setContent(
                        new VBox(
                                8,
                                new Label("SSH password"),
                                password,
                                new Label("Private-key passphrase"),
                                passphrase));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.setResultConverter(
                button ->
                        button == ButtonType.OK
                                ? new Credentials(password.getText(), passphrase.getText())
                                : null);
        dialog.setOnHidden(
                event -> {
                    prompt = null;
                    password.clear();
                    passphrase.clear();
                    decision.complete(dialog.getResult());
                });
        dialog.show();
    }

    /** Checks whether the tab was closed before a new opening stage begins. */
    private void checkCancelled() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted())
            throw new InterruptedException("X11 opening cancelled");
    }
}
