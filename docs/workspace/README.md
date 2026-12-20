# Arrange sessions, read notices and quit

[Open and close an IP-KVM console](../consoles/README.md) · [Handbook](../README.md) · [Distinguish launcher, browser and optional display checks](../package/README.md)

## Procedure
<!-- doc: id=workspace.use kind=task audience=user,developer -->
<!-- relates: WORKSPACE-01 WORKSPACE-02 WORKSPACE-03 WORKSPACE-04 -->

Drag a tab header over another group. Use an edge for a split or the centre to join tabs. Escape cancels before release. Use **View → Split Right** or **Split Down** on a group with multiple tabs. Moving a session should preserve its content. A native title bar moves the whole window.

Choose **Help → About SSH Auto Connect** for the version, license and third-party notices. The System tab offers a limited report. Use **Quit** to stop sessions. Closing the main window can hide it when the tray is available. Finish transfers and review drafts before quitting.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| WORKSPACE-01 | Preview a split, cancel it and then split the active group twice. | The cancelled preview leaves a single group. The resulting nested groups preserve the original content. |
| WORKSPACE-02 | Invoke About through the application's Help action. | A window shows the local project license, third-party notices and resolved Java version. |
| WORKSPACE-03 | Request tray-only startup without an available tray backend. | The main stage remains visible. |
| WORKSPACE-04 | Copy the system report when the desktop clipboard is unavailable. | The System tab indicates failure when clipboard publication returns false. |

## Implementation
<!-- doc: id=workspace.design kind=implementation audience=developer -->
<!-- relates: WORKSPACE-01 WORKSPACE-02 WORKSPACE-03 WORKSPACE-04 -->

[SSHAutoConnect 296-318](../../src/main/java/de/kneitzel/SSHAutoConnect.java#L296-L318) assembles the application menus and selects macOS system-menu integration. [AboutWindow 48-89](../../src/main/java/de/kneitzel/AboutWindow.java#L48-L89) constructs a local report and reads bundled text. [SSHAutoConnect 471-503](../../src/main/java/de/kneitzel/SSHAutoConnect.java#L471-L503) delegates docking to NeitzelLib. [SessionFullScreen](../../src/main/java/de/kneitzel/ui/SessionFullScreen.java) moves eligible sessions into a dedicated window. [SSHAutoConnect 2065-2139](../../src/main/java/de/kneitzel/SSHAutoConnect.java#L2065-L2139) handles unsaved changes and coordinated cleanup.

## Operations
<!-- doc: id=workspace.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: WORKSPACE-01 WORKSPACE-02 WORKSPACE-03 WORKSPACE-04 -->

A hidden main window may be accessible from the tray's Open action. If the tray cannot be installed, expect an accessible main window. On a missing notice, record the exact build and check the packaged resources. Keep **Copy details** from connection diagnostics separate from the limited **Copy system information** report. Check the clipboard status before pasting.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| WORKSPACE-01 | [SSHAutoConnect 471-503](../../src/main/java/de/kneitzel/SSHAutoConnect.java#L471-L503) | [AppLifecycleTest 615-668](../../src/test/java/de/kneitzel/AppLifecycleTest.java#L615-L668) · Complete |
| WORKSPACE-02 | [AboutWindow 48-89](../../src/main/java/de/kneitzel/AboutWindow.java#L48-L89) | [AppLifecycleTest 193-213](../../src/test/java/de/kneitzel/AppLifecycleTest.java#L193-L213) · Complete |
| WORKSPACE-03 | [SSHAutoConnect 390-434](../../src/main/java/de/kneitzel/SSHAutoConnect.java#L390-L434) | [AppLifecycleTest 1326-1329](../../src/test/java/de/kneitzel/AppLifecycleTest.java#L1326-L1329) · Complete |
| WORKSPACE-04 | [AboutWindow 48-62](../../src/main/java/de/kneitzel/AboutWindow.java#L48-L62) | **Partial** · [aboutClipboardResult](../../src/test/java/de/kneitzel/AppLifecycleTest.java) (aeb4b02, Linux ARM64, Temurin 25, JavaFX 27.0.1.1, Xvfb with Openbox) · Native Help navigation opened About. The clipboard matched all four lines and the success label. When the clipboard rejected the second write, the label changed to `Clipboard unavailable.` The sentinel stayed unchanged. Repeat on the supported desktops, including the macOS system menu. |

[Return to the handbook](../README.md)
