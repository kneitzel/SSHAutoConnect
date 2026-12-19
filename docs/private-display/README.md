# Operate the WeirdX process

[Choose ordinary or independent X11 terminals](../forwarding/README.md) · [Handbook](../README.md) · [Separate local input from target layout](../keyboard/README.md)

## Procedure
<!-- doc: id=private-display.use kind=task audience=user,developer -->
<!-- relates: DISPLAY-01 DISPLAY-02 DISPLAY-03 -->

Use the [standalone JAR or executable](../../README.md#optional-private-display-server). Choose the integrated mode for a private virtual screen. Enable **rootless** for individual application windows. A stage appears when the remote application maps a window. With an explicit integrated backend on a separate tab, the server can start on demand.

Choose a matching server for German Apple input, a German virtual map or keyboard rules. Reopen the display after changing layout settings. Closing only the last X window can leave the shell and display available.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| DISPLAY-01 | Start the standalone JAR with a keyboard policy, connect locally and close. | The server runs in a distinct process with the host Java executable, accepts the authorized setup and exits on closure. |
| DISPLAY-02 | Serialize the resolved keyboard policy containing text and chord rules. | The binary record contains the expected layout flags, modifiers and output kinds without trailing bytes. |
| DISPLAY-03 | Use a launcher that cannot acknowledge non-default keyboard settings. | Startup reports a keyboard-specific incompatibility for configured input. Default settings use the original failure path. |

## Implementation
<!-- doc: id=private-display.design kind=implementation audience=developer -->
<!-- relates: DISPLAY-01 DISPLAY-02 DISPLAY-03 -->

[LocalX11Server 89-132](../../src/main/java/de/kneitzel/runtime/LocalX11Server.java#L89-L132) discovers the launcher. [LocalX11Server 174-225](../../src/main/java/de/kneitzel/runtime/LocalX11Server.java#L174-L225) creates an authorization file and Unix socket in a private directory. For a JAR it uses the host Java executable and JavaFX base and graphics in a separate process. [PrivateDisplay](../../src/main/java/de/kneitzel/runtime/PrivateDisplay.java) bridges the forwarded clients. This path uses the standalone socket protocol, independent of WeirdX's framed pipe helper.

[X11Keyboard 52-95](../../src/main/java/de/kneitzel/runtime/X11Keyboard.java#L52-L95) writes version-one data for non-default settings. [LocalX11Server 243-274](../../src/main/java/de/kneitzel/runtime/LocalX11Server.java#L243-L274) checks readiness. Parent stdin closure participates in terminating the child. The [qualification guide](../../prototypes/private-x11/README.md) distinguishes local fixtures and native interaction runs.

## Operations
<!-- doc: id=private-display.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: DISPLAY-01 DISPLAY-02 DISPLAY-03 -->

If the backend reports an incompatible keyboard build, check the explicit launcher path before the bundled copy. Reinstall the matching standalone version and reopen the connection. For leftover processes identify the owning tab or profile before shutting it down. Never include the authorization file or cookie in a report. On Windows integrated GUI support remains experimental.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| DISPLAY-01 | [LocalX11Server 174-225](../../src/main/java/de/kneitzel/runtime/LocalX11Server.java#L174-L225) | [LocalX11ServerTest 50-80](../../src/test/java/de/kneitzel/runtime/LocalX11ServerTest.java#L50-L80) · Complete |
| DISPLAY-02 | [X11Keyboard 52-95](../../src/main/java/de/kneitzel/runtime/X11Keyboard.java#L52-L95) | [X11KeyboardTest 33-58](../../src/test/java/de/kneitzel/runtime/X11KeyboardTest.java#L33-L58) · Complete |
| DISPLAY-03 | [LocalX11Server 243-274](../../src/main/java/de/kneitzel/runtime/LocalX11Server.java#L243-L274) | [X11KeyboardTest 66-78](../../src/test/java/de/kneitzel/runtime/X11KeyboardTest.java#L66-L78) · Complete |

[Return to the handbook](../README.md)
