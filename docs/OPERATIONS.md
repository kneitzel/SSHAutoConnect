# SSHAutoConnect · Operations and troubleshooting

[User guide](USER_GUIDE.md) · [Development](DEVELOPMENT.md) · [Specification](SPECIFICATION.md) · [Verification](VERIFICATION.md) · [Overview](README.md)

Choose the affected workflow. Check what was persisted before retrying a write.

Platform acceptance · [Run desktop checks](#run-desktop-checks)

## Contents

1. [Create, migrate and recover profiles](#create-migrate-and-recover-profiles)
2. [Recognize a server and choose credential storage](#recognize-a-server-and-choose-credential-storage)
3. [Connect, inspect mappings and resume setup](#connect-inspect-mappings-and-resume-setup)
4. [Run commands and disconnect deliberately](#run-commands-and-disconnect-deliberately)
5. [Browse independent local and SFTP locations](#browse-independent-local-and-sftp-locations)
6. [Copy, move, publish and recover files](#copy-move-publish-and-recover-files)
7. [Move files across windows and export a snapshot](#move-files-across-windows-and-export-a-snapshot)
8. [Open embedded and external terminals](#open-embedded-and-external-terminals)
9. [Choose ordinary or independent X11 terminals](#choose-ordinary-or-independent-x11-terminals)
10. [Operate the WeirdX process](#operate-the-weirdx-process)
11. [Separate local input from target layout](#separate-local-input-from-target-layout)
12. [Connect an RDP or VNC desktop](#connect-an-rdp-or-vnc-desktop)
13. [Open and close an IP-KVM console](#open-and-close-an-ip-kvm-console)
14. [Arrange sessions, read notices and quit](#arrange-sessions-read-notices-and-quit)
15. [Distinguish launcher, browser and optional display checks](#distinguish-launcher-browser-and-optional-display-checks)

## Create, migrate and recover profiles
<!-- doc: id=profiles.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: PROFILE-01 PROFILE-02 PROFILE-03 PROFILE-04 PROFILE-05 -->

Quit before preparing an offline copy of `config.json`. Protect legacy files because they can still contain plaintext secrets. Never rely on a JSON copy to transfer the operating system key.

Use these validation checks when reviewing a failed save.

| Setting | Accepted values and dependencies |
| --- | --- |
| Profile | A unique name, at most one SSH target and at least one target or endpoint. A VNC endpoint refers to that profile's SSH target. |
| Application | Cleanup time 1–3600 seconds. At least one local location. Parallel transfers 1–16. |
| SSH target | Host and user are required. Named commands have distinct names and 1–3600 second timeouts. Avoid duplicate local mapping ports within one target. |
| Reference | Each assignment names an existing command on that target and uses a matching target or mapping event. Each selected keyboard rule set must exist. |

For a load failure preserve the original bytes, check schema, duplicate IDs and stale references, repair a copy or restore the last known good file, then restart. For a failed save check directory permissions, free space and atomic replacement support.

## Recognize a server and choose credential storage
<!-- doc: id=identity.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: IDENTITY-01 IDENTITY-02 IDENTITY-03 IDENTITY-04 -->

A changed-key warning can indicate a rebuilt server or an unexpected endpoint. Stop and compare the host, port and independently confirmed key. Keep the current trust record during investigation. If the key store is unavailable, use session-only input and retain existing encrypted data. The optional [native store test](../src/test/java/de/kneitzel/NativeKeyStoreTest.java#L25) is separate from tests with a simulated store.

## Connect, inspect mappings and resume setup
<!-- doc: id=connections.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: SSH-01 SSH-02 SSH-03 SSH-04 -->

If a port bind fails, check whether another profile or process already occupies that local port. An accepted local connection alone does not establish that the remote service works. Check a harmless application-level response. After transport loss inspect the remote service before reconnecting. Startup auto-connect does not continuously recover dropped sessions.

## Run commands and disconnect deliberately
<!-- doc: id=commands.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: COMMAND-01 COMMAND-02 COMMAND-03 COMMAND-04 -->

An unconfirmed result leaves the remote effect unknown. Check the remote application before rerunning a command. Disconnect can complete locally despite cleanup errors. Retain the failed event and its timing, verify any remote services independently and review the budget before the next connection. Avoid logging sensitive command arguments or output.

## Browse independent local and SFTP locations
<!-- doc: id=navigation.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: FILES-01 FILES-02 -->

An unexpected drop leaves the affected listing disabled. Reconnect that target and check the reloaded directory. Refresh or change to a surviving parent if it has moved. Explicit disconnect closes the target's active remote browsers. A local view should survive. Check affected files individually because reloading a listing does not resume a transfer.

## Copy, move, publish and recover files
<!-- doc: id=transfers.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: TRANSFER-01 TRANSFER-02 TRANSFER-03 TRANSFER-04 -->

For **Unconfirmed**, refresh both listings and compare the destination with the expected content. Preserve the source until the result is known. A rejected overwrite and an unconfirmed publication require different recovery. For a reported staging path, confirm the operation has stopped before inspecting any leftovers. Review [the file guide](USER_GUIDE.md#conflicts-progress-and-interruptions) for type conflicts and unsupported links.

## Move files across windows and export a snapshot
<!-- doc: id=drag.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: DRAG-01 DRAG-02 -->

If preparation fails inspect free space and the file queue. Changing selection discards a pending, unoffered request. On an interrupted shutdown, inspect only the affected session's `sshautoconnect-export-…` directory after verifying all readers are finished. A prepared copy is temporary. [Snapshot details](USER_GUIDE.md#dragging-between-applications)

## Open embedded and external terminals
<!-- doc: id=shell.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: SHELL-01 SHELL-02 SHELL-03 -->

For an unexpected close, first distinguish the shell exit message from the SSH connection state. Confirm a second ordinary terminal can open. Compare local keyboard settings and remote encoding before interpreting unexpected characters. To diagnose a failed external launch check executable availability and independent SSH configuration, including host recognition and key path.

## Choose ordinary or independent X11 terminals
<!-- doc: id=forwarding.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: X11-01 X11-02 X11-03 X11-04 -->

For a missing remote DISPLAY check the selected mode and trust setting, remote forwarding policy and remote xauth installation. The system path additionally depends on local OpenSSH and authorization tools. Verify an existing local display before choosing it. Separate remote logins sharing one account may also share access to its authority records. Use the private-display chapter for launcher diagnosis.

## Operate the WeirdX process
<!-- doc: id=private-display.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: DISPLAY-01 DISPLAY-02 DISPLAY-03 -->

If the backend reports an incompatible keyboard build, check the explicit launcher path before the bundled copy. Reinstall the matching standalone version and reopen the connection. For leftover processes identify the owning tab or profile before shutting it down. Never include the authorization file or cookie in a report. On Windows integrated GUI support remains experimental.

## Separate local input from target layout
<!-- doc: id=keyboard.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: KEYS-01 KEYS-02 KEYS-03 -->

If one character appears twice, compare typed and composition events. If modifiers appear stuck, release focus and try again with built-in rules. If only target keys fail, confirm that the remote desktop layout still matches the tab. Hardware and input methods differ, so repeat with the user's active layout before declaring a regression.

## Connect an RDP or VNC desktop
<!-- doc: id=desktop.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: DESKTOP-01 DESKTOP-02 DESKTOP-03 DESKTOP-04 -->

On an RDP certificate mismatch check the saved certificate name and server identity before retrying. Do not substitute the loopback route address for the server identity. If SSH drops, reconnect it before reopening routed attempts. On a stalled VNC handshake cancel the attempt and verify the endpoint and permitted server modes. A greeting failure and a password rejection need different investigation.

## Open and close an IP-KVM console
<!-- doc: id=consoles.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: KVM-01 KVM-02 KVM-03 -->

If the tab cannot reach the device, verify address and reachability before closing and reopening it. If all devices fail, distinguish native initialization from a device error. Check the complete app image, supported architecture and [platform dependencies](../README.md#ip-kvm-consoles). Avoid putting credentials into URLs. Wait for coordinated shutdown before examining temporary data.

## Arrange sessions, read notices and quit
<!-- doc: id=workspace.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: WORKSPACE-01 WORKSPACE-02 WORKSPACE-03 WORKSPACE-04 -->

A hidden main window may be accessible from the tray's Open action. If the tray cannot be installed, expect an accessible main window. On a missing notice, record the exact build and check the packaged resources. Keep **Copy details** from connection diagnostics separate from the limited **Copy system information** report. Check the clipboard status before pasting.

## Distinguish launcher, browser and optional display checks
<!-- doc: id=package.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: PACKAGE-01 PACKAGE-02 PACKAGE-03 -->

For early exit check the launcher log, platform architecture, native libraries and complete bundle layout. For a surviving application with browser failures check the CEF helper and runtime files. For an isolated display failure check whether the selected package includes WeirdX, then the explicit launcher path. A separate display failure need not prevent ordinary SSH. Verify an approved replacement bundle on its target platform before removing the old one.

## Run desktop checks

Use a dedicated graphical test account on Linux x64, Windows x64 or macOS ARM64.
Reserve a 1600 × 1000 desktop with English menus, normal scaling, an empty
clipboard and no other activity. macOS requires accessibility permission for
the test process and access to System Events. Use a graphical session that
permits native input. From the project root run
`python3 scripts/check-desktop.py --disposable-desktop`. Add `--offline`
with cached build inputs. The command overwrites the clipboard and moves
the pointer. It starts a separate test JVM for each case and rejects stale,
missing, failed or skipped results.

- **WORKSPACE-04/A** opens Help through the native menu, checks all four
  clipboard lines and success feedback, then simulates a rejected write at
  the clipboard peer. The error must replace success and preserve a sentinel.
- **DRAG-02/A** uses loopback SFTP and a separate AWT process. The receiver
  first reads the eight bytes after tab closure. The original and snapshot
  must match until Application → Quit removes the snapshot.

Record revision, platform, desktop and the two Surefire results separately.
Delete the synthetic clipboard contents and close the test account afterwards.
