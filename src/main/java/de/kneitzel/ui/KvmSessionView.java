package de.kneitzel.ui;

import com.techsenger.ceffx.core.CefApp;
import com.techsenger.ceffx.core.CefBrowserSettings;
import com.techsenger.ceffx.core.CefClient;
import com.techsenger.ceffx.core.browser.CefBrowser;
import com.techsenger.ceffx.core.browser.CefBrowserFactory;
import com.techsenger.ceffx.core.browser.CefFrame;
import com.techsenger.ceffx.core.browser.CefRequestContext;
import com.techsenger.ceffx.core.handler.CefLifeSpanHandlerAdapter;
import com.techsenger.ceffx.core.handler.CefLoadHandlerAdapter;
import com.techsenger.ceffx.core.handler.CefRequestHandlerAdapter;
import com.techsenger.ceffx.core.network.CefRequest;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;

import java.io.IOException;
import java.net.URI;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Hosts exactly one console in a JavaFX node that can move with its dockable. */
public final class KvmSessionView extends BorderPane {
    /** Endpoint snapshot for this view. */
    private final URI uri;
    /** Receives the native browser teardown when this dockable closes. */
    private final Consumer<CompletableFuture<Void>> trackCleanup;
    /** Completion of native cleanup, including a close requested during creation. */
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    /** Status attached to this tab, independent of other open consoles. */
    private final Label status = new Label("Opening KVM console…");
    /** Whether the browser surface is attached and full-screen controls can be used. */
    private final SimpleBooleanProperty ready = new SimpleBooleanProperty();
    /** Native browser, published from its creation callback. */
    private volatile CefBrowser nativeBrowser;
    /** Prevents any pending JavaFX callback from restoring a closed surface. */
    private volatile boolean closed;
    /** Focusable rendering node owned by JavaFX. */
    private Node focusTarget;

    /**
     * Opens the console in its own browser and in-memory request context.
     * @param uri complete HTTP(S) device URL
     * @param fullScreenAction docking action for this view
     * @param trackCleanup receiver of asynchronous browser teardown
     */
    public KvmSessionView(URI uri, Runnable fullScreenAction, Consumer<CompletableFuture<Void>> trackCleanup) {
        this.uri = uri;
        this.trackCleanup = trackCleanup;
        var fullScreen = new Button();
        SessionFullScreen.bindButton(fullScreen, ready);
        fullScreen.setOnAction(event -> {
            try {
                fullScreenAction.run();
            } catch (RuntimeException error) {
                status.setText(Fx.message(error));
            }
        });
        status.setWrapText(true);
        var header = new HBox(8, fullScreen, status);
        header.setPadding(new Insets(7, 8, 7, 8));
        setTop(header);
        focusTarget = fullScreen;
        try {
            var app = CefRuntime.application();
            CefApp.runLater(() -> create(app));
        } catch (IOException | RuntimeException | LinkageError failure) {
            showFailure(failure);
        }
    }

    /** Prepares platform prerequisites for the packaged browser before launching JavaFX. */
    public static void prepareBrowserRuntime() {
        CefRuntime.prepareLinux();
    }

    /**
     * Releases the shared Chromium runtime after open tabs have been asked to close.
     * @return the application-wide browser teardown
     */
    public static CompletableFuture<Void> shutdownBrowserRuntime() {
        return CefRuntime.shutdown();
    }

    /**
     * Selects the browser's rendering surface for docking focus.
     * @return active browser surface or the console's toolbar button while loading
     */
    public Node focusTarget() {
        return focusTarget;
    }

    /** Detaches the JavaFX surface immediately and requests browser teardown once. */
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        ready.set(false);
        setCenter(null);
        if (!stopped.isDone()) {
            CefApp.runLater(this::closeNativeBrowser);
        }
        trackCleanup.accept(stopped.orTimeout(10, TimeUnit.SECONDS));
    }

    /**
     * Creates this tab's browser and handlers on the CEF thread.
     * @param app shared Chromium runtime
     */
    private void create(CefApp app) {
        if (closed) {
            stopped.complete(null);
            return;
        }
        CefClient client = null;
        CefRequestContext context = null;
        try {
            client = app.createClient();
            if (CefApp.getState() != CefApp.CefAppState.INITIALIZED) {
                throw new IllegalStateException("Chromium initialization did not complete.");
            }
            installHandlers(client);
            context = CefRequestContext.createContext(null);
            var settings = new CefBrowserSettings();
            var browser = CefBrowserFactory.create(client, uri.toASCIIString(), true, false, context, settings);
            browser.createImmediately();
            Platform.runLater(() -> attach(browser));
        } catch (RuntimeException | LinkageError failure) {
            if (context != null) {
                context.dispose();
            }
            if (client != null) {
                client.dispose();
            }
            showFailure(failure);
        }
    }

    /**
     * Registers load diagnostics and waits for native close before releasing the client.
     * @param client client dedicated to this tab
     */
    private void installHandlers(CefClient client) {
        client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
            /** {@inheritDoc} */
            @Override
            public boolean onBeforePopup(CefBrowser browser, CefFrame frame, String url, String target) {
                return true;
            }

            /** {@inheritDoc} */
            @Override
            public void onAfterCreated(CefBrowser browser) {
                nativeBrowser = browser;
                if (closed) {
                    CefApp.runLater(KvmSessionView.this::closeNativeBrowser);
                }
            }

            /** {@inheritDoc} */
            @Override
            public void onBeforeClose(CefBrowser browser) {
                CefApp.runLater(() -> {
                    nativeBrowser = null;
                    client.dispose();
                    stopped.complete(null);
                });
            }
        });
        client.addLoadHandler(new CefLoadHandlerAdapter() {
            /** {@inheritDoc} */
            @Override
            public void onLoadStart(CefBrowser browser, CefFrame frame, CefRequest.TransitionType transitionType) {
                if (frame.isMain()) showStatus("Opening KVM console…");
            }

            /** {@inheritDoc} */
            @Override
            public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                if (frame.isMain() && httpStatusCode > 0) {
                    showStatus(httpStatusCode < 400 ? "" : "KVM device returned HTTP " + httpStatusCode + ".");
                }
            }

            /** {@inheritDoc} */
            @Override
            public void onLoadError(CefBrowser browser, CefFrame frame, ErrorCode errorCode,
                                    String errorText, String failedUrl) {
                if (frame.isMain() && errorCode != ErrorCode.ERR_ABORTED) {
                    showStatus("Could not reach the KVM device. Check its address and open the console again.");
                }
            }
        });
        client.addRequestHandler(new CefRequestHandlerAdapter() {
            /** {@inheritDoc} */
            @Override
            public boolean onBeforeBrowse(CefBrowser browser, CefFrame frame, CefRequest request,
                                          boolean userGesture, boolean redirect) {
                if (!frame.isMain()) return false;
                String url = request.getURL();
                return !url.regionMatches(true, 0, "http://", 0, 7)
                        && !url.regionMatches(true, 0, "https://", 0, 8);
            }
        });
    }

    /**
     * Installs the existing browser surface without restarting the underlying session on moves.
     * @param browser browser that owns the surface
     */
    private void attach(CefBrowser browser) {
        if (closed) return;
        var pane = browser.getPane();
        focusTarget = pane.getChildrenUnmodifiable().stream()
                .filter(Canvas.class::isInstance)
                .findFirst()
                .orElse(pane);
        setCenter(pane);
        ready.set(true);
        focusTarget.requestFocus();
    }

    /** Closes the native browser when it exists; otherwise its creation callback will close it. */
    private void closeNativeBrowser() {
        var browser = nativeBrowser;
        if (browser != null) browser.close(true);
    }

    /**
     * Reports startup failure with the native cleanup already complete.
     * @param failure startup diagnostic without browser data
     */
    private void showFailure(Throwable failure) {
        stopped.complete(null);
        showStatus("Could not open the KVM browser. " + Fx.message(failure));
    }

    /**
     * Updates the chrome of an open tab from a CEF callback.
     * @param message status message, or empty when the page loaded
     */
    private void showStatus(String message) {
        Platform.runLater(() -> {
            if (!closed) status.setText(message);
        });
    }
}
