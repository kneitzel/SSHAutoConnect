package de.kneitzel;

import de.kneitzel.model.*;
import de.kneitzel.runtime.TargetCoordinator;
import de.kneitzel.ui.Fx;
import de.kneitzel.ui.RdpSessionView;
import javafx.scene.control.*;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.*;
import org.bouncycastle.cert.jcajce.*;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import javax.net.ssl.*;
import java.math.BigInteger;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Ephemeral certificate chain and negotiation-only RDP peer in a dedicated test JVM. */
final class RoutedIdentity {
    /** Test issuer name. */
    private final X500Name issuer = new X500Name("CN=Fixture");
    /** Test issuer key pair, never persisted. */
    private final KeyPair authority;
    /** Same key and validity for both server identities. */
    private final KeyPair server;
    /** Shared validity start. */
    private final Date from = new Date(System.currentTimeMillis() - 60000);
    /** Shared validity end. */
    private final Date to = new Date(System.currentTimeMillis() + 3600000);
    /** Only this disposable test issuer is trusted. */
    private final X509Certificate ca;

    /**
     * Generates an ephemeral CA and server key.
     * @throws Exception on fixture initialization errors
     */
    RoutedIdentity() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        authority = generator.generateKeyPair();
        server = generator.generateKeyPair();
        ca = certificate(null, 1);
    }

    /**
     * Creates a test certificate with a controlled DNS identity.
     * @param name test name or null for the issuer
     * @param serial certificate number
     * @return test certificate
     * @throws Exception on fixture creation failure
     */
    private X509Certificate certificate(String name, long serial) throws Exception {
        var builder = new JcaX509v3CertificateBuilder(issuer, BigInteger.valueOf(serial), from, to,
                name == null ? issuer : new X500Name("CN=Peer"),
                (name == null ? authority : server).getPublic());
        builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(name == null));
        if (name != null) builder.addExtension(Extension.subjectAlternativeName, false,
                new GeneralNames(new GeneralName(GeneralName.dNSName, name)));
        var signer = new JcaContentSignerBuilder("SHA256withRSA").build(authority.getPrivate());
        return new JcaX509CertificateConverter().getCertificate(builder.build(signer));
    }

    /**
     * Checks both identities through the same SSH target and loopback endpoint.
     * @param coordinator established test SSH connection
     * @param temporary private JUnit directory
     * @throws Exception if a connection, assertion or cleanup fails
     */
    void check(TargetCoordinator coordinator, Path temporary) throws Exception {
        var store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setCertificateEntry("fixture", ca);
        var path = temporary.resolve("trust.p12");
        var token = UUID.randomUUID().toString();
        try (var out = Files.newOutputStream(path)) {
            store.store(out, token.toCharArray());
        }
        String previous = System.setProperty("javax.net.ssl.trustStore", path.toString());
        String password = System.setProperty("javax.net.ssl.trustStorePassword", token);
        try (var listener = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))) {
            listener.setSoTimeout(8000);
            for (boolean matches : List.of(false, true)) {
                var leaf = certificate(matches ? "windows.test" : "other.test", matches ? 3 : 2);
                store.setKeyEntry("peer", server.getPrivate(), new char[0], new X509Certificate[]{leaf, ca});
                var manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                manager.init(store, new char[0]);
                var tls = SSLContext.getInstance("TLS");
                tls.init(manager.getKeyManagers(), null, null);
                attempt(listener, tls, coordinator, matches);
            }
        } finally {
            if (previous == null) System.clearProperty("javax.net.ssl.trustStore");
            else System.setProperty("javax.net.ssl.trustStore", previous);
            if (password == null) System.clearProperty("javax.net.ssl.trustStorePassword");
            else System.setProperty("javax.net.ssl.trustStorePassword", password);
            Files.deleteIfExists(path);
        }
    }

    /**
     * Stops at the first application byte after TLS. No Windows authentication is implemented.
     * @param listener local test endpoint
     * @param tls test peer identity
     * @param coordinator established SSH connection
     * @param matches whether the SAN is correct
     * @throws Exception if the two ends disagree or time out
     */
    private static void attempt(ServerSocket listener, SSLContext tls, TargetCoordinator coordinator,
                                boolean matches) throws Exception {
        var peer = new FutureTask<Boolean>(() -> {
            try (var raw = listener.accept()) {
                raw.setSoTimeout(6000);
                assertEquals(19, raw.getInputStream().readNBytes(19).length);
                raw.getOutputStream().write(HexFormat.of().parseHex("030000130ed000000000000200080002000000"));
                try (var socket = (SSLSocket) tls.getSocketFactory().createSocket(raw, "localhost",
                        listener.getLocalPort(), true)) {
                    socket.setUseClientMode(false);
                    socket.startHandshake();
                    return socket.getInputStream().read() >= 0;
                } catch (SSLException | SocketException rejected) {
                    if (matches) throw rejected;
                    return false;
                }
            }
        });
        Thread.startVirtualThread(peer);
        var endpoint = new DesktopEndpoint("rdp", "Fixture", DesktopProtocol.RDP,
                "127.0.0.1", listener.getLocalPort(), coordinator.targetId(), "windows.test", "fixture", null);
        var events = new CopyOnWriteArrayList<String>();
        var cleanup = new CopyOnWriteArrayList<CompletableFuture<Void>>();
        var view = Fx.call(() -> {
            var form = new RdpSessionView(endpoint, KeyboardSource.LEGACY, () -> coordinator, () -> {}, cleanup::add);
            new javafx.scene.Scene(form);
            ((Label) form.lookup("#status")).textProperty().addListener((o, before, value) -> events.add(value));
            ((PasswordField) form.lookup("#password")).setText("fixture");
            ((Button) form.lookup("#connect")).fire();
            return form;
        });
        try {
            assertEquals(matches, peer.get(12, TimeUnit.SECONDS), events::toString);
            for (int i = 0; i < 100 && events.stream().noneMatch(s -> s.startsWith(matches
                    ? "Signing in" : "Windows certificate verification failed")); i++) Thread.sleep(30);
            assertTrue(events.contains("Opening the SSH route…"), events::toString);
            assertEquals(matches, events.contains("Signing in to Windows…"), events::toString);
            assertEquals(!matches, events.stream().anyMatch(s ->
                    s.startsWith("Windows certificate verification failed")), events::toString);
        } finally {
            Fx.call(() -> { view.close(); return null; });
            for (var pending : cleanup) pending.get(5, TimeUnit.SECONDS);
        }
    }
}
