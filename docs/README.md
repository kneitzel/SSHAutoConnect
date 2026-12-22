# SSH Auto Connect · Product handbook

[User guide](USER_GUIDE.md) · [Operations and troubleshooting](OPERATIONS.md) · [Development](DEVELOPMENT.md) · [Specification](SPECIFICATION.md) · [Verification](VERIFICATION.md)

**1.1.3-SNAPSHOT · checkout 9513005 · 19 December 2026** · [Release history](../Changes.md) · [Project home](../README.md)

For a first connection use the [user guide](USER_GUIDE.md#get-started). For a workstation build start with the [developer guide](DEVELOPMENT.md#build-and-run). The following chapters connect each task to the corresponding rule, failure path, implementation and check. These are development sources. Consult the release history before assuming a packaged version has the same menus.

## Which connection do I need?

| Task | Required state | What ends the activity |
| --- | --- | --- |
| Browse local folders | Application running | Close that Files tab |
| Run a named command, use a configured port or browse SFTP | Connected profile with that SSH target | End the command or file operation, or disconnect the target |
| Use an embedded shell | Live SSH profile, possibly a separate X11 backend for the shell | Close its tab or disconnect |
| Open a separate X11 Terminal | Profile with SSH settings and an independent login | Close the X11 tab |
| Connect a direct Windows desktop | RDP endpoint, no SSH target required | End that RDP attempt |
| Use routed RDP or VNC | Active SSH profile and a desktop endpoint | End the attempt or lose its route |
| Open a device console | Reachable IP-KVM endpoint, independently authenticated | Close that browser tab |

## Tasks and contracts

| Capability | Rules | Tasks | Implementation | Operations | Verification |
| --- | --- | --- | --- | --- | --- |
| [Create, migrate and recover profiles](USER_GUIDE.md#create-migrate-and-recover-profiles) | [PROFILE](SPECIFICATION.md#profiles) | [Procedure](USER_GUIDE.md#create-migrate-and-recover-profiles) | [Design](DEVELOPMENT.md#create-migrate-and-recover-profiles) | [Recovery](OPERATIONS.md#create-migrate-and-recover-profiles) | [Tests](VERIFICATION.md#create-migrate-and-recover-profiles) |
| [Recognize a server and choose credential storage](USER_GUIDE.md#recognize-a-server-and-choose-credential-storage) | [IDENTITY](SPECIFICATION.md#identity) | [Procedure](USER_GUIDE.md#recognize-a-server-and-choose-credential-storage) | [Design](DEVELOPMENT.md#recognize-a-server-and-choose-credential-storage) | [Recovery](OPERATIONS.md#recognize-a-server-and-choose-credential-storage) | [Tests](VERIFICATION.md#recognize-a-server-and-choose-credential-storage) |
| [Connect, inspect mappings and resume setup](USER_GUIDE.md#connect-inspect-mappings-and-resume-setup) | [SSH](SPECIFICATION.md#connections) | [Procedure](USER_GUIDE.md#connect-inspect-mappings-and-resume-setup) | [Design](DEVELOPMENT.md#connect-inspect-mappings-and-resume-setup) | [Recovery](OPERATIONS.md#connect-inspect-mappings-and-resume-setup) | [Tests](VERIFICATION.md#connect-inspect-mappings-and-resume-setup) |
| [Run commands and disconnect deliberately](USER_GUIDE.md#run-commands-and-disconnect-deliberately) | [COMMAND](SPECIFICATION.md#commands) | [Procedure](USER_GUIDE.md#run-commands-and-disconnect-deliberately) | [Design](DEVELOPMENT.md#run-commands-and-disconnect-deliberately) | [Recovery](OPERATIONS.md#run-commands-and-disconnect-deliberately) | [Tests](VERIFICATION.md#run-commands-and-disconnect-deliberately) |
| [Browse independent local and SFTP locations](USER_GUIDE.md#browse-independent-local-and-sftp-locations) | [FILES](SPECIFICATION.md#navigation) | [Procedure](USER_GUIDE.md#browse-independent-local-and-sftp-locations) | [Design](DEVELOPMENT.md#browse-independent-local-and-sftp-locations) | [Recovery](OPERATIONS.md#browse-independent-local-and-sftp-locations) | [Tests](VERIFICATION.md#browse-independent-local-and-sftp-locations) |
| [Copy, move, publish and recover files](USER_GUIDE.md#copy-move-publish-and-recover-files) | [TRANSFER](SPECIFICATION.md#transfers) | [Procedure](USER_GUIDE.md#copy-move-publish-and-recover-files) | [Design](DEVELOPMENT.md#copy-move-publish-and-recover-files) | [Recovery](OPERATIONS.md#copy-move-publish-and-recover-files) | [Tests](VERIFICATION.md#copy-move-publish-and-recover-files) |
| [Move files across windows and export a snapshot](USER_GUIDE.md#move-files-across-windows-and-export-a-snapshot) | [DRAG](SPECIFICATION.md#drag) | [Procedure](USER_GUIDE.md#move-files-across-windows-and-export-a-snapshot) | [Design](DEVELOPMENT.md#move-files-across-windows-and-export-a-snapshot) | [Recovery](OPERATIONS.md#move-files-across-windows-and-export-a-snapshot) | [Tests](VERIFICATION.md#move-files-across-windows-and-export-a-snapshot) |
| [Open embedded and external terminals](USER_GUIDE.md#open-embedded-and-external-terminals) | [SHELL](SPECIFICATION.md#shell) | [Procedure](USER_GUIDE.md#open-embedded-and-external-terminals) | [Design](DEVELOPMENT.md#open-embedded-and-external-terminals) | [Recovery](OPERATIONS.md#open-embedded-and-external-terminals) | [Tests](VERIFICATION.md#open-embedded-and-external-terminals) |
| [Choose ordinary or independent X11 terminals](USER_GUIDE.md#choose-ordinary-or-independent-x11-terminals) | [X11](SPECIFICATION.md#forwarding) | [Procedure](USER_GUIDE.md#choose-ordinary-or-independent-x11-terminals) | [Design](DEVELOPMENT.md#choose-ordinary-or-independent-x11-terminals) | [Recovery](OPERATIONS.md#choose-ordinary-or-independent-x11-terminals) | [Tests](VERIFICATION.md#choose-ordinary-or-independent-x11-terminals) |
| [Operate the WeirdX process](USER_GUIDE.md#operate-the-weirdx-process) | [DISPLAY](SPECIFICATION.md#private-display) | [Procedure](USER_GUIDE.md#operate-the-weirdx-process) | [Design](DEVELOPMENT.md#operate-the-weirdx-process) | [Recovery](OPERATIONS.md#operate-the-weirdx-process) | [Tests](VERIFICATION.md#operate-the-weirdx-process) |
| [Separate local input from target layout](USER_GUIDE.md#separate-local-input-from-target-layout) | [KEYS](SPECIFICATION.md#keyboard) | [Procedure](USER_GUIDE.md#separate-local-input-from-target-layout) | [Design](DEVELOPMENT.md#separate-local-input-from-target-layout) | [Recovery](OPERATIONS.md#separate-local-input-from-target-layout) | [Tests](VERIFICATION.md#separate-local-input-from-target-layout) |
| [Connect an RDP or VNC desktop](USER_GUIDE.md#connect-an-rdp-or-vnc-desktop) | [DESKTOP](SPECIFICATION.md#desktop) | [Procedure](USER_GUIDE.md#connect-an-rdp-or-vnc-desktop) | [Design](DEVELOPMENT.md#connect-an-rdp-or-vnc-desktop) | [Recovery](OPERATIONS.md#connect-an-rdp-or-vnc-desktop) | [Tests](VERIFICATION.md#connect-an-rdp-or-vnc-desktop) |
| [Open and close an IP-KVM console](USER_GUIDE.md#open-and-close-an-ip-kvm-console) | [KVM](SPECIFICATION.md#consoles) | [Procedure](USER_GUIDE.md#open-and-close-an-ip-kvm-console) | [Design](DEVELOPMENT.md#open-and-close-an-ip-kvm-console) | [Recovery](OPERATIONS.md#open-and-close-an-ip-kvm-console) | [Tests](VERIFICATION.md#open-and-close-an-ip-kvm-console) |
| [Arrange sessions, read notices and quit](USER_GUIDE.md#arrange-sessions-read-notices-and-quit) | [WORKSPACE](SPECIFICATION.md#workspace) | [Procedure](USER_GUIDE.md#arrange-sessions-read-notices-and-quit) | [Design](DEVELOPMENT.md#arrange-sessions-read-notices-and-quit) | [Recovery](OPERATIONS.md#arrange-sessions-read-notices-and-quit) | [Tests](VERIFICATION.md#arrange-sessions-read-notices-and-quit) |
| [Distinguish launcher, browser and optional display checks](USER_GUIDE.md#distinguish-launcher-browser-and-optional-display-checks) | [PACKAGE](SPECIFICATION.md#package) | [Procedure](USER_GUIDE.md#distinguish-launcher-browser-and-optional-display-checks) | [Design](DEVELOPMENT.md#distinguish-launcher-browser-and-optional-display-checks) | [Recovery](OPERATIONS.md#distinguish-launcher-browser-and-optional-display-checks) | [Tests](VERIFICATION.md#distinguish-launcher-browser-and-optional-display-checks) |

## Where state lives

```mermaid
flowchart TD
  Editor[Profile drafts] --> Store[ConfigurationRepository]
  Store --> App[SSHAutoConnect]
  App --> Coordinator[TargetCoordinator per SSH target]
  Coordinator --> Transport[JschTransport]
  Transport --> SSH[Commands, mappings and SFTP]
  Transport --> Shell[Shell or ProfileX11]
  Shell --> Term[JediTermFX]
  App --> Separate[Independent X11 terminal]
  Separate --> Backend[System display or WeirdX process]
  App --> Queue[Shared file queue]
  Queue --> Files[Local or transport-bound jobs]
  App --> Devices[RDP, VNC or KVM tabs]
  Devices --> Route[Optional SSH route]
  Devices --> Browser[CEF for KVM]
```

The [POM](../pom.xml) selects NeitzelLib 1.0.11, JediTermFX 2.0.0 and JavaFX 27.0.1.1. A newer sibling checkout does not change the resolved libraries. See the [build driver](../scripts/Build.java) for snapshot handling. WeirdX is a separate process. The [native workflow](../.github/workflows/native-build.yml#L81-L88) pins [WeirdX f4b95a5](https://github.com/kneitzel/WeirdX/tree/f4b95a532e09d4bf9733d61a02651e9f1416df36) for configured platform checks. Keep the matching source archive and [notices](../THIRD-PARTY-LICENSES.md) with applicable distributions.

## Example handover between two operators

A profile has a command that starts a test service, a mapping from 18080 to 8080 and a second independent mapping. The first operator reports **Partly connected**. The second operator should establish which of these states applies before reconnecting.

| Observation | Check first | Follow-up |
| --- | --- | --- |
| Neither port is active | Required session command result | [Check the remote service](USER_GUIDE.md#run-commands-and-disconnect-deliberately). A timeout can leave it running. |
| Only one mapping failed to start | Local port conflict and mapping preparation | [Resume setup](USER_GUIDE.md#connect-inspect-mappings-and-resume-setup) once the conflict is resolved. |
| A port works but status is incomplete | Required command after forwarding | Check its effect. Retry can leave the working tunnel in place. |
| The whole transport disappeared | State of remote changes, files and independent tabs | [Inspect destinations](USER_GUIDE.md#copy-move-publish-and-recover-files) before reconnecting. Setup starts afresh. |

This sequence uses loopback mappings on a test system. Never include a real service password or an unedited connection report in a handover.

## Incident checklist

1. Record OS, app, Java and JavaFX versions via [About](USER_GUIDE.md#arrange-sessions-read-notices-and-quit). Determine the owning profile and whether this is an independent tab, a target-wide session or one file operation.
2. Distinguish a failed attempt from a lost acknowledgement. Inspect the destination before retrying commands and file mutations. Reconnecting can repeat setup commands.
3. Save the exact UI status and event ordering. Redact host names, private paths and command output before sharing. Omit credentials, cookies and keys.
4. Reproduce in a disposable profile with synthetic data. Keep the original configuration intact and check whether other profiles still work.

## Evidence scope

Each complete row links a matching assertion for the stated outcome. Partial and missing rows include additional checks. This describes assertion coverage. It does not imply a successful package launch, host interoperability or a fresh run of every linked test.

On 19 December 2026 a focused macOS offline JVM run passed 99 tests including temporary loopback SSH and SFTP, simulated coordinator failures, terminal keyboard events, desktop routing and the local standalone WeirdX JAR. The JAR matched all 51 compiled classes in the e6b8818 checkout, whose tree matches the workflow pin. The GUI lifecycle, native key store, device sign-in, container and release workflows were outside this run. See the [extension checklist](DEVELOPMENT.md#validation-and-extension-checklist) for additional qualification.
