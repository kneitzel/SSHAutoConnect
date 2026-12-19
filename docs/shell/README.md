# Open embedded and external terminals

[Move files across windows and export a snapshot](../drag/README.md) · [Handbook](../README.md) · [Choose ordinary or independent X11 terminals](../forwarding/README.md)

## Procedure
<!-- doc: id=shell.use kind=task audience=user,developer -->
<!-- relates: SHELL-01 SHELL-02 SHELL-03 -->

Connect a profile and open **New terminal** twice. Start in one shell, switch tabs, then close the first. The second shell has its own working directory and process lifetime. Use **Full Screen** for a dedicated window and **Return to main** to dock again.

For an independent OS client choose **SSH tools → More → External terminal**. Provide credentials through that client. Linux uses the configured terminal executable, Windows uses Windows Terminal and macOS uses Terminal.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| SHELL-01 | Open two shells without X11 and close the first. | The SSH connection and the second interactive shell remain usable. |
| SHELL-02 | Pass a private key path containing spaces and a host argument to the external command builder. | The identity path stays one argument and the destination follows the argument delimiter. |
| SHELL-03 | Send committed text followed by Control+C and a left arrow through the terminal widget. | The recording connector receives one UTF-8 result and the expected control and arrow bytes. |

## Implementation
<!-- doc: id=shell.design kind=implementation audience=developer -->
<!-- relates: SHELL-01 SHELL-02 SHELL-03 -->

[SSHAutoConnect 544-594](../../src/main/java/de/kneitzel/SSHAutoConnect.java#L544-L594) associates each embedded view with its owner. [SshTerminalView](../../src/main/java/de/kneitzel/ui/SshTerminalView.java) integrates JediTermFX. [SshTtyConnector 34-98](../../src/main/java/de/kneitzel/ui/SshTtyConnector.java#L34-L98) decodes UTF-8 output, sends keys, forwards columns and rows, and distinguishes shell exit from transport loss. [JschTransport 105-169](../../src/main/java/de/kneitzel/runtime/JschTransport.java#L105-L169) opens an ordinary PTY or delegates to a prepared X11 backend. [TerminalLauncher 15-62](../../src/main/java/de/kneitzel/runtime/TerminalLauncher.java#L15-L62) constructs an external launch separately.

## Operations
<!-- doc: id=shell.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: SHELL-01 SHELL-02 SHELL-03 -->

For an unexpected close, first distinguish the shell exit message from the SSH connection state. Confirm a second ordinary terminal can open. Compare local keyboard settings and remote encoding before interpreting unexpected characters. To diagnose a failed external launch check executable availability and independent SSH configuration, including host recognition and key path.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| SHELL-01 | [JschTransport 105-169](../../src/main/java/de/kneitzel/runtime/JschTransport.java#L105-L169) | [SshIntegrationTest 117-136](../../src/test/java/de/kneitzel/SshIntegrationTest.java#L117-L136) · Complete |
| SHELL-02 | [TerminalLauncher 15-36](../../src/main/java/de/kneitzel/runtime/TerminalLauncher.java#L15-L36) | [TerminalLauncherTest 17-26](../../src/test/java/de/kneitzel/TerminalLauncherTest.java#L17-L26) · Complete |
| SHELL-03 | [SshTerminalWidget](../../src/main/java/de/kneitzel/ui/SshTerminalWidget.java) | [SshTerminalKeyboardTest 48-68](../../src/test/java/de/kneitzel/ui/SshTerminalKeyboardTest.java#L48-L68) · Complete |

[Return to the handbook](../README.md)
