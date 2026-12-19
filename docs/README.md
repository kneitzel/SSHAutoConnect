# SSH Auto Connect · Product handbook

**1.1.3-SNAPSHOT · checkout 9513005 · 19 December 2026** · [Release history](../Changes.md) · [Project home](../README.md)

For a first connection use the [user guide](user-guide.md#get-started). For a workstation build start with the [developer guide](developer-guide.md#build-and-run). The following chapters connect each task to the corresponding rule, failure path, implementation and check. These are development sources. Consult the release history before assuming a packaged version has the same menus.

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
| [Create, migrate and recover profiles](profiles/README.md) | [PROFILE](profiles/README.md#functional-specification) | [Procedure](profiles/README.md#procedure) | [Design](profiles/README.md#implementation) | [Recovery](profiles/README.md#operations) | [Tests](profiles/README.md#verification-by-rule) |
| [Recognize a server and choose credential storage](identity/README.md) | [IDENTITY](identity/README.md#functional-specification) | [Procedure](identity/README.md#procedure) | [Design](identity/README.md#implementation) | [Recovery](identity/README.md#operations) | [Tests](identity/README.md#verification-by-rule) |
| [Connect, inspect mappings and resume setup](connections/README.md) | [SSH](connections/README.md#functional-specification) | [Procedure](connections/README.md#procedure) | [Design](connections/README.md#implementation) | [Recovery](connections/README.md#operations) | [Tests](connections/README.md#verification-by-rule) |
| [Run commands and disconnect deliberately](commands/README.md) | [COMMAND](commands/README.md#functional-specification) | [Procedure](commands/README.md#procedure) | [Design](commands/README.md#implementation) | [Recovery](commands/README.md#operations) | [Tests](commands/README.md#verification-by-rule) |
| [Browse independent local and SFTP locations](navigation/README.md) | [FILES](navigation/README.md#functional-specification) | [Procedure](navigation/README.md#procedure) | [Design](navigation/README.md#implementation) | [Recovery](navigation/README.md#operations) | [Tests](navigation/README.md#verification-by-rule) |
| [Copy, move, publish and recover files](transfers/README.md) | [TRANSFER](transfers/README.md#functional-specification) | [Procedure](transfers/README.md#procedure) | [Design](transfers/README.md#implementation) | [Recovery](transfers/README.md#operations) | [Tests](transfers/README.md#verification-by-rule) |
| [Move files across windows and export a snapshot](drag/README.md) | [DRAG](drag/README.md#functional-specification) | [Procedure](drag/README.md#procedure) | [Design](drag/README.md#implementation) | [Recovery](drag/README.md#operations) | [Tests](drag/README.md#verification-by-rule) |
| [Open embedded and external terminals](shell/README.md) | [SHELL](shell/README.md#functional-specification) | [Procedure](shell/README.md#procedure) | [Design](shell/README.md#implementation) | [Recovery](shell/README.md#operations) | [Tests](shell/README.md#verification-by-rule) |
| [Choose ordinary or independent X11 terminals](forwarding/README.md) | [X11](forwarding/README.md#functional-specification) | [Procedure](forwarding/README.md#procedure) | [Design](forwarding/README.md#implementation) | [Recovery](forwarding/README.md#operations) | [Tests](forwarding/README.md#verification-by-rule) |
| [Operate the WeirdX process](private-display/README.md) | [DISPLAY](private-display/README.md#functional-specification) | [Procedure](private-display/README.md#procedure) | [Design](private-display/README.md#implementation) | [Recovery](private-display/README.md#operations) | [Tests](private-display/README.md#verification-by-rule) |
| [Separate local input from target layout](keyboard/README.md) | [KEYS](keyboard/README.md#functional-specification) | [Procedure](keyboard/README.md#procedure) | [Design](keyboard/README.md#implementation) | [Recovery](keyboard/README.md#operations) | [Tests](keyboard/README.md#verification-by-rule) |
| [Connect an RDP or VNC desktop](desktop/README.md) | [DESKTOP](desktop/README.md#functional-specification) | [Procedure](desktop/README.md#procedure) | [Design](desktop/README.md#implementation) | [Recovery](desktop/README.md#operations) | [Tests](desktop/README.md#verification-by-rule) |
| [Open and close an IP-KVM console](consoles/README.md) | [KVM](consoles/README.md#functional-specification) | [Procedure](consoles/README.md#procedure) | [Design](consoles/README.md#implementation) | [Recovery](consoles/README.md#operations) | [Tests](consoles/README.md#verification-by-rule) |
| [Arrange sessions, read notices and quit](workspace/README.md) | [WORKSPACE](workspace/README.md#functional-specification) | [Procedure](workspace/README.md#procedure) | [Design](workspace/README.md#implementation) | [Recovery](workspace/README.md#operations) | [Tests](workspace/README.md#verification-by-rule) |
| [Distinguish launcher, browser and optional display checks](package/README.md) | [PACKAGE](package/README.md#functional-specification) | [Procedure](package/README.md#procedure) | [Design](package/README.md#implementation) | [Recovery](package/README.md#operations) | [Tests](package/README.md#verification-by-rule) |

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
| Neither port is active | Required session command result | [Check the remote service](commands/README.md). A timeout can leave it running. |
| Only one mapping failed to start | Local port conflict and mapping preparation | [Resume setup](connections/README.md) once the conflict is resolved. |
| A port works but status is incomplete | Required command after forwarding | Check its effect. Retry can leave the working tunnel in place. |
| The whole transport disappeared | State of remote changes, files and independent tabs | [Inspect destinations](transfers/README.md) before reconnecting. Setup starts afresh. |

This sequence uses loopback mappings on a test system. Never include a real service password or an unedited connection report in a handover.

## Incident checklist

1. Record OS, app, Java and JavaFX versions via [About](workspace/README.md). Determine the owning profile and whether this is an independent tab, a target-wide session or one file operation.
2. Distinguish a failed attempt from a lost acknowledgement. Inspect the destination before retrying commands and file mutations. Reconnecting can repeat setup commands.
3. Save the exact UI status and event ordering. Redact host names, private paths and command output before sharing. Omit credentials, cookies and keys.
4. Reproduce in a disposable profile with synthetic data. Keep the original configuration intact and check whether other profiles still work.

## Evidence scope

Each complete row links a matching assertion for the stated outcome. Partial and missing rows include additional checks. This describes assertion coverage. It does not imply a successful package launch, host interoperability or a fresh run of every linked test.

On 19 December 2026 a focused macOS offline JVM run passed 99 tests including temporary loopback SSH and SFTP, simulated coordinator failures, terminal keyboard events, desktop routing and the local standalone WeirdX JAR. The JAR matched all 51 compiled classes in the e6b8818 checkout, whose tree matches the workflow pin. The GUI lifecycle, native key store, device sign-in, container and release workflows were outside this run. See the [extension checklist](developer-guide.md#validation-and-extension-checklist) for additional qualification.
