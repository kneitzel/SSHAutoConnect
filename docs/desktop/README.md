# Connect an RDP or VNC desktop

[Separate local input from target layout](../keyboard/README.md) · [Handbook](../README.md) · [Open and close an IP-KVM console](../consoles/README.md)

## Procedure
<!-- doc: id=desktop.use kind=task audience=user,developer -->
<!-- relates: DESKTOP-01 DESKTOP-02 DESKTOP-03 DESKTOP-04 -->

Under **Desktop endpoints** choose direct RDP or routing through SSH. For a route connect the SSH target first. Under **Connection → Devices** select **Open**, check the Windows layout and enter credentials for the attempt. Verify the expected certificate identity independently before any trust decision. The endpoint's certificate name can differ from its route.

VNC always needs the SSH target. Open its endpoint, enter the VNC password and connect. Check the server's authentication and encoding choices against the [VNC limitations](../../README.md#vnc-over-ssh). Click the desktop to direct keyboard input there.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| DESKTOP-01 | Open two SSH desktop forwards and release the first. | Each has a distinct loopback listener. The second still relays data. |
| DESKTOP-02 | Attempt direct RDP without an SSH target and override the keyboard layout. | The attempt reaches a local RDP peer and the stored layout is preserved. |
| DESKTOP-03 | Cancel VNC before the server greeting or while the route is pending. | The open connection and forward close or the pending route is cancelled, finishing disconnected. |
| DESKTOP-04 | Present an RDP certificate with the wrong server name over an SSH route. | The attempt rejects the name mismatch before Windows sign-in. |

## Implementation
<!-- doc: id=desktop.design kind=implementation audience=developer -->
<!-- relates: DESKTOP-01 DESKTOP-02 DESKTOP-03 DESKTOP-04 -->

[TargetCoordinator 198-237](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L198-L237) acquires a per-attempt route when needed. [JschTransport 185-209](../../src/main/java/de/kneitzel/runtime/JschTransport.java#L185-L209) uses an independent loopback port. [RdpSessionView 166-273](../../src/main/java/de/kneitzel/ui/RdpSessionView.java#L166-L273) selects the route and passes options into the NeitzelLib RDP client. The application handles approval prompts while certificate and protocol processing belong to the library. NeitzelLib 1.0.11 checks [identity through a local port](https://github.com/kneitzel/NeitzelLib/blob/5c51be314c17b933e9158c4c9686829292bfbe32/rdp/src/test/java/de/neitzel/rdp/SecureTransportTest.java#L103-L111) and [the authentication boundary](https://github.com/kneitzel/NeitzelLib/blob/5c51be314c17b933e9158c4c9686829292bfbe32/rdp/src/test/java/de/neitzel/rdp/SecureTransportTest.java#L341-L353) in its own fixtures. [VncConnection 150-210](../../src/main/java/de/kneitzel/runtime/VncConnection.java#L150-L210) owns the Vernacular client and [VncDesktopView](../../src/main/java/de/kneitzel/ui/VncDesktopView.java) handles the surface.

## Operations
<!-- doc: id=desktop.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: DESKTOP-01 DESKTOP-02 DESKTOP-03 DESKTOP-04 -->

On an RDP certificate mismatch check the saved certificate name and server identity before retrying. Do not substitute the loopback route address for the server identity. If SSH drops, reconnect it before reopening routed attempts. On a stalled VNC handshake cancel the attempt and verify the endpoint and permitted server modes. A greeting failure and a password rejection need different investigation.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| DESKTOP-01 | [JschTransport 185-209](../../src/main/java/de/kneitzel/runtime/JschTransport.java#L185-L209) | [SshIntegrationTest 330-355](../../src/test/java/de/kneitzel/SshIntegrationTest.java#L330-L355) · Complete |
| DESKTOP-02 | [RdpSessionView 166-244](../../src/main/java/de/kneitzel/ui/RdpSessionView.java#L166-L244) | [AppLifecycleTest 498-552](../../src/test/java/de/kneitzel/AppLifecycleTest.java#L498-L552) · Complete |
| DESKTOP-03 | [VncConnection 268-289](../../src/main/java/de/kneitzel/runtime/VncConnection.java#L268-L289) | [VncConnectionTest 27-70](../../src/test/java/de/kneitzel/runtime/VncConnectionTest.java#L27-L70) · Complete |
| DESKTOP-04 | [RdpSessionView 166-273](../../src/main/java/de/kneitzel/ui/RdpSessionView.java#L166-L273) | **Complete** · [Cross-project test](https://github.com/kneitzel/NeitzelLib/blob/5c51be314c17b933e9158c4c9686829292bfbe32/rdp/src/test/java/de/neitzel/rdp/SecureTransportTest.java#L195-L214) · [RoutedIdentity](../../src/test/java/de/kneitzel/RoutedIdentity.java) (aeb4b02, Linux ARM64, Temurin 25, JavaFX 27.0.1.1, Xvfb, isolated test CA and loopback peers) · Through the SSH lease the wrong SAN produced the certificate error without sign-in or application bytes. The matching SAN reached the first authentication byte. |

[Return to the handbook](../README.md)
