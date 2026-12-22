# SSHAutoConnect · Verification

[Remaining checks](#remaining-checks)

[User guide](USER_GUIDE.md) · [Operations and troubleshooting](OPERATIONS.md) · [Development](DEVELOPMENT.md) · [Specification](SPECIFICATION.md) · [Overview](README.md)

Rule IDs connect the expected behavior with the corresponding checks.

## Contents

[Assessments](#assessments) · [Checks by rule](#verification-by-rule)

- [Create, migrate and recover profiles](#profiles)
- [Recognize a server and choose credential storage](#identity)
- [Connect, inspect mappings and resume setup](#connections)
- [Run commands and disconnect deliberately](#commands)
- [Browse independent local and SFTP locations](#navigation)
- [Copy, move, publish and recover files](#transfers)
- [Move files across windows and export a snapshot](#drag)
- [Open embedded and external terminals](#shell)
- [Choose ordinary or independent X11 terminals](#forwarding)
- [Operate the WeirdX process](#private-display)
- [Separate local input from target layout](#keyboard)
- [Connect an RDP or VNC desktop](#desktop)
- [Open and close an IP-KVM console](#consoles)
- [Arrange sessions, read notices and quit](#workspace)
- [Distinguish launcher, browser and optional display checks](#package)

## Assessments

December 2026 assessment. **Complete** covers the stated case within the scope of its evidence. **Partial** records a remaining check. The tables at the end map each rule to code and checks.

### Profiles

**Create, migrate and recover profiles** · [Rules](SPECIFICATION.md#profiles) · [Code and tests](#create-migrate-and-recover-profiles)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| PROFILE-01/A | Complete | Load a version-one document and save it successfully. → Load upgrades in memory and leaves the original bytes alone. Save writes the current schema. | [RepositoryTest.java](../src/test/java/de/kneitzel/RepositoryTest.java#L73-L112) | — |
| PROFILE-02/A | Complete | Read a legacy record containing start and stop commands. → Review retains both command names and a single start assignment. The original is unchanged and the new JSON excludes the plaintext password. | [RepositoryTest.java](../src/test/java/de/kneitzel/RepositoryTest.java#L504-L525) | — |
| PROFILE-03/A | Complete | Load malformed JSON, then try saving through the same repository. → Load and save both fail and the malformed bytes remain intact. | [RepositoryTest.java](../src/test/java/de/kneitzel/RepositoryTest.java#L392-L399) | — |
| PROFILE-04/A | Complete | Fail the final replacement of a valid configuration. → The previous document survives and the temporary file is removed. | [RepositoryTest.java](../src/test/java/de/kneitzel/RepositoryTest.java#L439-L454) | — |
| PROFILE-05/A | Complete | Try duplicate profile names, an unknown assigned command and duplicate local mapping ports separately. → Validation rejects each candidate before persistence. | [RepositoryTest.java](../src/test/java/de/kneitzel/RepositoryTest.java#L459-L472) | — |

### Identity

**Recognize a server and choose credential storage** · [Rules](SPECIFICATION.md#identity) · [Code and tests](#recognize-a-server-and-choose-credential-storage)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| IDENTITY-01/A | Complete | Decline a previously unknown SSH host in a fresh fixture. → The connection fails without creating a trust file. | [SshIntegrationTest.java](../src/test/java/de/kneitzel/SshIntegrationTest.java#L248-L251) | — |
| IDENTITY-02/A | Complete | Present a different key at a previously accepted endpoint. → Connection fails without offering ordinary first-use acceptance. | [SshIntegrationTest.java](../src/test/java/de/kneitzel/SshIntegrationTest.java#L259-L284) | — |
| IDENTITY-03/A | Complete | Protect the same credentials twice and attempt decryption under a different target ID. → The nonces differ. The wrong target cannot decrypt the saved envelope. | [CredentialProtectionTest.java](../src/test/java/de/kneitzel/CredentialProtectionTest.java#L54-L71) | — |
| IDENTITY-04/A | Complete | Lose the existing key and try to replace an encrypted envelope silently. → The operation fails without creating a replacement key. | [CredentialProtectionTest.java](../src/test/java/de/kneitzel/CredentialProtectionTest.java#L80-L88) | — |

### Connections

**Connect, inspect mappings and resume setup** · [Rules](SPECIFICATION.md#connections) · [Code and tests](#connect-inspect-mappings-and-resume-setup)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| SSH-01/A | Complete | Start a configured mapping against the fixture and exchange bytes. → The local client receives the forwarded payload. | [SshIntegrationTest.java](../src/test/java/de/kneitzel/SshIntegrationTest.java#L292-L319) | — |
| SSH-02/A | Complete | A required session preparation fails before mapping setup. → Mapping creation is skipped. A successful retry reaches connected state. | [CoordinatorTest.java](../src/test/java/de/kneitzel/CoordinatorTest.java#L284-L296) | — |
| SSH-03/A | Complete | Only the second of two mappings fails on first setup. Retry it. → Both finish active. The first is installed once and successful preparation is not repeated. | [CoordinatorTest.java](../src/test/java/de/kneitzel/CoordinatorTest.java#L259-L274) | — |
| SSH-04/A | Complete | A required command fails after a tunnel starts. Retry setup. → The partly connected session retains its tunnel and proceeds with incomplete commands. | [CoordinatorTest.java](../src/test/java/de/kneitzel/CoordinatorTest.java#L306-L323) | — |

### Commands

**Run commands and disconnect deliberately** · [Rules](SPECIFICATION.md#commands) · [Code and tests](#run-commands-and-disconnect-deliberately)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| COMMAND-01/A | Complete | A best-effort command fails during setup and the user invokes retry. → Connection stays complete and the optional command is not run twice. | [CoordinatorTest.java](../src/test/java/de/kneitzel/CoordinatorTest.java#L333-L343) | — |
| COMMAND-02/A | Complete | Edit a command during a partly connected session and run manually. → The session uses its captured command and tracked setup remains incomplete until retry. | [CoordinatorTest.java](../src/test/java/de/kneitzel/CoordinatorTest.java#L400-L413) | — |
| COMMAND-03/A | Complete | Let a timed command exceed its deadline on a POSIX fixture. → The result is unconfirmed and a subsequent command still succeeds. | [SshIntegrationTest.java](../src/test/java/de/kneitzel/SshIntegrationTest.java#L921-L932) | — |
| COMMAND-04/A | Complete | Disconnect with slow cleanup and a one-second budget. → The fixture disconnects within its three-second observation window. | [CoordinatorTest.java](../src/test/java/de/kneitzel/CoordinatorTest.java#L450-L461) | — |

### Navigation

**Browse independent local and SFTP locations** · [Rules](SPECIFICATION.md#navigation) · [Code and tests](#browse-independent-local-and-sftp-locations)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| FILES-01/A | Complete | Wait with a file change queued behind active work and submit folder reads. → Navigation completes before the waiting change, which can run afterwards. | [FileQueueTest.java](../src/test/java/de/kneitzel/runtime/FileQueueTest.java#L44-L75) | — |
| FILES-02/A | Complete | Lose the SSH session, reconnect, refresh, then deliberately disconnect. → Remote browsers recover after reconnect and the local browser remains after disconnect. | [AppLifecycleTest.java](../src/test/java/de/kneitzel/AppLifecycleTest.java#L994-L1090) | — |

### Transfers

**Copy, move, publish and recover files** · [Rules](SPECIFICATION.md#transfers) · [Code and tests](#copy-move-publish-and-recover-files)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| TRANSFER-01/A | Complete | Move several colliding files and choose overwrite, skip and cancellation in order. → The completed move persists. The skipped and cancelled sources and existing destinations survive. | [FileOperationsTest.java](../src/test/java/de/kneitzel/runtime/FileOperationsTest.java#L38-L60) | — |
| TRANSFER-02/A | Complete | Attempt to copy a tree into its own child. → The operation fails without recurring into a new nested tree. | [FileOperationsTest.java](../src/test/java/de/kneitzel/runtime/FileOperationsTest.java#L67-L75) | — |
| TRANSFER-03/A | Complete | Create a new local file from staging while another file already occupies the destination. → Exclusive publication refuses replacement and preserves the existing content. | [SftpFilesTest.java](../src/test/java/de/kneitzel/runtime/SftpFilesTest.java#L26-L35) | — |
| TRANSFER-04/A | Complete | Compare a rejected remote replacement with a lost publication acknowledgement. → The first leaves the original file. The second reports unconfirmed even though the fixture has the replacement. | [SshIntegrationTest.java](../src/test/java/de/kneitzel/SshIntegrationTest.java#L784-L819) | — |

### Drag

**Move files across windows and export a snapshot** · [Rules](SPECIFICATION.md#drag) · [Code and tests](#move-files-across-windows-and-export-a-snapshot)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| DRAG-01/A | Complete | Compare same-location and cross-location drag defaults and apply an explicit modifier. → The modifier selects the requested action, with copy winning if both modifiers are set. | [FileDragTest.java](../src/test/java/de/kneitzel/ui/FileDragTest.java#L13-L19) | — |
| DRAG-02/A | Partial | Complete preparation, offer the snapshot and close the original tab. → An external reader can continue reading its copy until coordinated application shutdown. | [SshIntegrationTest.java](../src/test/java/de/kneitzel/SshIntegrationTest.java) | Repeat through normal application Quit on the supported desktops. |

### Shell

**Open embedded and external terminals** · [Rules](SPECIFICATION.md#shell) · [Code and tests](#open-embedded-and-external-terminals)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| SHELL-01/A | Complete | Open two shells without X11 and close the first. → The SSH connection and the second interactive shell remain usable. | [SshIntegrationTest.java](../src/test/java/de/kneitzel/SshIntegrationTest.java#L117-L136) | — |
| SHELL-02/A | Complete | Pass a private key path containing spaces and a host argument to the external command builder. → The identity path stays one argument and the destination follows the argument delimiter. | [TerminalLauncherTest.java](../src/test/java/de/kneitzel/TerminalLauncherTest.java#L17-L26) | — |
| SHELL-03/A | Complete | Send committed text followed by Control+C and a left arrow through the terminal widget. → The recording connector receives one UTF-8 result and the expected control and arrow bytes. | [SshTerminalKeyboardTest.java](../src/test/java/de/kneitzel/ui/SshTerminalKeyboardTest.java#L48-L68) | — |

### Forwarding

**Choose ordinary or independent X11 terminals** · [Rules](SPECIFICATION.md#forwarding) · [Code and tests](#choose-ordinary-or-independent-x11-terminals)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| X11-01/A | Complete | No profile display backend is available when forwarding is requested. → A diagnostic remains visible and the fallback shell is usable. | [ProfileX11Test.java](../src/test/java/de/kneitzel/runtime/ProfileX11Test.java#L127-L137) | — |
| X11-02/A | Complete | Probe an absent display in Automatic mode and then an authorization failure. → Only confirmed absence permits opted-in private fallback. The selected trust is retained and errors propagate. | [X11DisplayChoiceTest.java](../src/test/java/de/kneitzel/runtime/X11DisplayChoiceTest.java#L26-L61) | — |
| X11-03/A | Complete | Request forwarding on two normal terminals using the same prepared private backend. → The fixture observes the same forwarded authorization and the second shell still responds after the first closes. | [SshIntegrationTest.java](../src/test/java/de/kneitzel/SshIntegrationTest.java#L146-L191) | — |
| X11-04/A | Complete | Resolve the Windows local display from override, environment or fallback. → An override takes priority and the fixture rejects a nonlocal address. | [WindowsX11Test.java](../src/test/java/de/kneitzel/runtime/WindowsX11Test.java#L30-L36) | — |

### Private-display

**Operate the WeirdX process** · [Rules](SPECIFICATION.md#private-display) · [Code and tests](#operate-the-weirdx-process)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| DISPLAY-01/A | Complete | Start the standalone JAR with a keyboard policy, connect locally and close. → The server runs in a distinct process with the host Java executable, accepts the authorized setup and exits on closure. | [LocalX11ServerTest.java](../src/test/java/de/kneitzel/runtime/LocalX11ServerTest.java#L50-L80) | — |
| DISPLAY-02/A | Complete | Serialize the resolved keyboard policy containing text and chord rules. → The binary record contains the expected layout flags, modifiers and output kinds without trailing bytes. | [X11KeyboardTest.java](../src/test/java/de/kneitzel/runtime/X11KeyboardTest.java#L33-L58) | — |
| DISPLAY-03/A | Complete | Use a launcher that cannot acknowledge non-default keyboard settings. → Startup reports a keyboard-specific incompatibility for configured input. Default settings use the original failure path. | [X11KeyboardTest.java](../src/test/java/de/kneitzel/runtime/X11KeyboardTest.java#L66-L78) | — |

### Keyboard

**Separate local input from target layout** · [Rules](SPECIFICATION.md#keyboard) · [Code and tests](#separate-local-input-from-target-layout)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| KEYS-01/A | Complete | Deliver composed input followed by the corresponding typed event. → The committed sequence appears only once. | [SessionKeyboardTest.java](../src/test/java/de/kneitzel/input/SessionKeyboardTest.java#L25-L42) | — |
| KEYS-02/A | Complete | Hold a modifier across translated keys and lose focus. → The test releases the held keys and modifier in the expected order. | [SessionKeyboardTest.java](../src/test/java/de/kneitzel/input/SessionKeyboardTest.java#L78-L88) | — |
| KEYS-03/A | Complete | Use Option+L with Unicode available, then force target keys on German and US Windows layouts. → The Unicode path sends @. Target-key paths use distinct German and US key sequences. | [RdpKeyboardTest.java](../src/test/java/de/kneitzel/ui/RdpKeyboardTest.java#L55-L78) | — |

### Desktop

**Connect an RDP or VNC desktop** · [Rules](SPECIFICATION.md#desktop) · [Code and tests](#connect-an-rdp-or-vnc-desktop)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| DESKTOP-01/A | Complete | Open two SSH desktop forwards and release the first. → Each has a distinct loopback listener. The second still relays data. | [SshIntegrationTest.java](../src/test/java/de/kneitzel/SshIntegrationTest.java#L330-L355) | — |
| DESKTOP-02/A | Complete | Attempt direct RDP without an SSH target and override the keyboard layout. → The attempt reaches a local RDP peer and the stored layout is preserved. | [AppLifecycleTest.java](../src/test/java/de/kneitzel/AppLifecycleTest.java#L498-L552) | — |
| DESKTOP-03/A | Complete | Cancel VNC before the server greeting or while the route is pending. → The open connection and forward close or the pending route is cancelled, finishing disconnected. | [VncConnectionTest.java](../src/test/java/de/kneitzel/runtime/VncConnectionTest.java#L27-L70) | — |
| DESKTOP-04/A | Complete | Present an RDP certificate with the wrong server name over an SSH route. → The attempt rejects the name mismatch before Windows sign-in. | [RoutedIdentity.java](../src/test/java/de/kneitzel/RoutedIdentity.java) | — |

### Consoles

**Open and close an IP-KVM console** · [Rules](SPECIFICATION.md#consoles) · [Code and tests](#open-and-close-an-ip-kvm-console)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| KVM-01/A | Complete | Save multiple supported console URLs in a profile without SSH. → Reload retains the endpoints and explicit port. Unsupported URLs fail validation. | [RepositoryTest.java](../src/test/java/de/kneitzel/RepositoryTest.java#L305-L327) | — |
| KVM-02/A | Complete | Add two endpoints and switch to that profile. → Each device offers an Open control while the profile has no SSH connect action. | [AppLifecycleTest.java](../src/test/java/de/kneitzel/AppLifecycleTest.java#L1319-L1356) | — |
| KVM-03/A | Complete | Open two consoles for a test endpoint. → Each has its own request context and sign-in state. | [PackagedKvmCheck.java](../src/test/java/de/kneitzel/PackagedKvmCheck.java) | — |

### Workspace

**Arrange sessions, read notices and quit** · [Rules](SPECIFICATION.md#workspace) · [Code and tests](#arrange-sessions-read-notices-and-quit)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| WORKSPACE-01/A | Complete | Preview a split, cancel it and then split the active group twice. → The cancelled preview leaves a single group. The resulting nested groups preserve the original content. | [AppLifecycleTest.java](../src/test/java/de/kneitzel/AppLifecycleTest.java#L615-L668) | — |
| WORKSPACE-02/A | Complete | Invoke About through the application's Help action. → A window shows the local project license, third-party notices and resolved Java version. | [AppLifecycleTest.java](../src/test/java/de/kneitzel/AppLifecycleTest.java#L193-L213) | — |
| WORKSPACE-03/A | Complete | Request tray-only startup without an available tray backend. → The main stage remains visible. | [AppLifecycleTest.java](../src/test/java/de/kneitzel/AppLifecycleTest.java#L1377-L1380) | — |
| WORKSPACE-04/A | Partial | Copy the system report when the desktop clipboard is unavailable. → The System tab indicates failure when clipboard publication returns false. | [AppLifecycleTest.java](../src/test/java/de/kneitzel/AppLifecycleTest.java) | Repeat on the supported desktops, including the macOS system menu. |

### Package

**Distinguish launcher, browser and optional display checks** · [Rules](SPECIFICATION.md#package) · [Code and tests](#distinguish-launcher-browser-and-optional-display-checks)

| Case | Status | Outcome | Evidence | Remaining check |
| --- | --- | --- | --- | --- |
| PACKAGE-01/A | Complete | Run a newly packaged application through the launcher smoke check with an isolated home. → The process stays alive for the ten-second observation window. | [smoke-launcher.py](../.github/scripts/smoke-launcher.py#L10-L39) | — |
| PACKAGE-02/A | Complete | Run the packaged browser fixture with two synthetic consoles. → Both confirm decoded frames and helper processes terminate after shutdown. | [KvmPackageSmoke.java](../.github/scripts/KvmPackageSmoke.java#L93-L154) | — |
| PACKAGE-03/A | Complete | Configure a test image with a standalone WeirdX JAR in the application library directory. → Discovery selects the JAR beside the application and the fixture starts a separate JVM. | [LocalX11ServerTest.java](../src/test/java/de/kneitzel/runtime/LocalX11ServerTest.java#L50-L80) | — |

## Verification by rule

### Create, migrate and recover profiles

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| PROFILE-01 | [ConfigurationRepository 55-81](../src/main/java/de/kneitzel/config/ConfigurationRepository.java#L55-L81) | [RepositoryTest 73-112](../src/test/java/de/kneitzel/RepositoryTest.java#L73-L112) · Complete |
| PROFILE-02 | [LegacyMigration 37-118](../src/main/java/de/kneitzel/config/LegacyMigration.java#L37-L118) | [RepositoryTest 504-525](../src/test/java/de/kneitzel/RepositoryTest.java#L504-L525) · Complete |
| PROFILE-03 | [ConfigurationRepository 136-140](../src/main/java/de/kneitzel/config/ConfigurationRepository.java#L136-L140) | [RepositoryTest 392-399](../src/test/java/de/kneitzel/RepositoryTest.java#L392-L399) · Complete |
| PROFILE-04 | [ConfigurationRepository 136-171](../src/main/java/de/kneitzel/config/ConfigurationRepository.java#L136-L171) | [RepositoryTest 439-454](../src/test/java/de/kneitzel/RepositoryTest.java#L439-L454) · Complete |
| PROFILE-05 | [Configurations 61-234](../src/main/java/de/kneitzel/config/Configurations.java#L61-L234) | [RepositoryTest 459-472](../src/test/java/de/kneitzel/RepositoryTest.java#L459-L472) · Complete |

### Recognize a server and choose credential storage

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| IDENTITY-01 | [VerifiedHostKeys 51-98](../src/main/java/de/kneitzel/runtime/VerifiedHostKeys.java#L51-L98) | [SshIntegrationTest 248-251](../src/test/java/de/kneitzel/SshIntegrationTest.java#L248-L251) · Complete |
| IDENTITY-02 | [VerifiedHostKeys 60-76](../src/main/java/de/kneitzel/runtime/VerifiedHostKeys.java#L60-L76) | [SshIntegrationTest 259-284](../src/test/java/de/kneitzel/SshIntegrationTest.java#L259-L284) · Complete |
| IDENTITY-03 | [CredentialProtection 41-111](../src/main/java/de/kneitzel/security/CredentialProtection.java#L41-L111) | [CredentialProtectionTest 54-71](../src/test/java/de/kneitzel/CredentialProtectionTest.java#L54-L71) · Complete |
| IDENTITY-04 | [CredentialProtection 41-82](../src/main/java/de/kneitzel/security/CredentialProtection.java#L41-L82) | [CredentialProtectionTest 80-88](../src/test/java/de/kneitzel/CredentialProtectionTest.java#L80-L88) · Complete |

### Connect, inspect mappings and resume setup

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| SSH-01 | [JschTransport 175-181](../src/main/java/de/kneitzel/runtime/JschTransport.java#L175-L181) | [SshIntegrationTest 292-319](../src/test/java/de/kneitzel/SshIntegrationTest.java#L292-L319) · Complete |
| SSH-02 | [TargetCoordinator 345-358](../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L345-L358) | [CoordinatorTest 284-296](../src/test/java/de/kneitzel/CoordinatorTest.java#L284-L296) · Complete |
| SSH-03 | [TargetCoordinator 332-375](../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L332-L375) | [CoordinatorTest 259-274](../src/test/java/de/kneitzel/CoordinatorTest.java#L259-L274) · Complete |
| SSH-04 | [TargetCoordinator 345-375](../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L345-L375) | [CoordinatorTest 306-323](../src/test/java/de/kneitzel/CoordinatorTest.java#L306-L323) · Complete |

### Run commands and disconnect deliberately

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| COMMAND-01 | [TargetCoordinator 389-433](../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L389-L433) | [CoordinatorTest 333-343](../src/test/java/de/kneitzel/CoordinatorTest.java#L333-L343) · Complete |
| COMMAND-02 | [TargetCoordinator 434-466](../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L434-L466) | [CoordinatorTest 400-413](../src/test/java/de/kneitzel/CoordinatorTest.java#L400-L413) · Complete |
| COMMAND-03 | [JschTransport 211-260](../src/main/java/de/kneitzel/runtime/JschTransport.java#L211-L260) | [SshIntegrationTest 921-932](../src/test/java/de/kneitzel/SshIntegrationTest.java#L921-L932) · Complete |
| COMMAND-04 | [TargetCoordinator 471-537](../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L471-L537) | [CoordinatorTest 450-461](../src/test/java/de/kneitzel/CoordinatorTest.java#L450-L461) · Complete |

### Browse independent local and SFTP locations

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| FILES-01 | [FileQueue 127-163](../src/main/java/de/kneitzel/runtime/FileQueue.java#L127-L163) | [FileQueueTest 44-75](../src/test/java/de/kneitzel/runtime/FileQueueTest.java#L44-L75) · Complete |
| FILES-02 | [FilesView 207-266](../src/main/java/de/kneitzel/ui/FilesView.java#L207-L266) | [AppLifecycleTest 994-1090](../src/test/java/de/kneitzel/AppLifecycleTest.java#L994-L1090) · Complete |

### Copy, move, publish and recover files

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| TRANSFER-01 | [FileOperations 187-274](../src/main/java/de/kneitzel/runtime/FileOperations.java#L187-L274) | [FileOperationsTest 38-60](../src/test/java/de/kneitzel/runtime/FileOperationsTest.java#L38-L60) · Complete |
| TRANSFER-02 | [FileOperations 93-142](../src/main/java/de/kneitzel/runtime/FileOperations.java#L93-L142) | [FileOperationsTest 67-75](../src/test/java/de/kneitzel/runtime/FileOperationsTest.java#L67-L75) · Complete |
| TRANSFER-03 | [SftpFiles 369-415](../src/main/java/de/kneitzel/runtime/SftpFiles.java#L369-L415) | [SftpFilesTest 26-35](../src/test/java/de/kneitzel/runtime/SftpFilesTest.java#L26-L35) · Complete |
| TRANSFER-04 | [SftpFiles 225-271](../src/main/java/de/kneitzel/runtime/SftpFiles.java#L225-L271) | [SshIntegrationTest 784-819](../src/test/java/de/kneitzel/SshIntegrationTest.java#L784-L819) · Complete |

### Move files across windows and export a snapshot

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| DRAG-01 | [DragModifiers](../src/main/java/de/kneitzel/ui/DragModifiers.java) | [FileDragTest 13-19](../src/test/java/de/kneitzel/ui/FileDragTest.java#L13-L19) · Complete |
| DRAG-02 | [FileActions 123-154](../src/main/java/de/kneitzel/ui/FileActions.java#L123-L154) | **Partial** · [delayedNativeExport](../src/test/java/de/kneitzel/SshIntegrationTest.java) (aeb4b02, Linux ARM64, Temurin 25, JavaFX 27.0.1.1, Xvfb and Openbox, loopback SFTP) · A separate AWT process accepted the SFTP drag, waited for FilesView.close, then read all eight bytes. The remote original matched. FileActions.shutdown removed the snapshot. Repeat through normal application Quit on the supported desktops. |

### Open embedded and external terminals

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| SHELL-01 | [JschTransport 105-169](../src/main/java/de/kneitzel/runtime/JschTransport.java#L105-L169) | [SshIntegrationTest 117-136](../src/test/java/de/kneitzel/SshIntegrationTest.java#L117-L136) · Complete |
| SHELL-02 | [TerminalLauncher 15-36](../src/main/java/de/kneitzel/runtime/TerminalLauncher.java#L15-L36) | [TerminalLauncherTest 17-26](../src/test/java/de/kneitzel/TerminalLauncherTest.java#L17-L26) · Complete |
| SHELL-03 | [SshTerminalWidget](../src/main/java/de/kneitzel/ui/SshTerminalWidget.java) | [SshTerminalKeyboardTest 48-68](../src/test/java/de/kneitzel/ui/SshTerminalKeyboardTest.java#L48-L68) · Complete |

### Choose ordinary or independent X11 terminals

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| X11-01 | [ProfileX11 103-137](../src/main/java/de/kneitzel/runtime/ProfileX11.java#L103-L137) | [ProfileX11Test 127-137](../src/test/java/de/kneitzel/runtime/ProfileX11Test.java#L127-L137) · Complete |
| X11-02 | [X11DisplayChoice 26-34](../src/main/java/de/kneitzel/runtime/X11DisplayChoice.java#L26-L34) | [X11DisplayChoiceTest 26-61](../src/test/java/de/kneitzel/runtime/X11DisplayChoiceTest.java#L26-L61) · Complete |
| X11-03 | [ProfileX11 140-187](../src/main/java/de/kneitzel/runtime/ProfileX11.java#L140-L187) | [SshIntegrationTest 146-191](../src/test/java/de/kneitzel/SshIntegrationTest.java#L146-L191) · Complete |
| X11-04 | [WindowsX11](../src/main/java/de/kneitzel/runtime/WindowsX11.java) | [WindowsX11Test 30-36](../src/test/java/de/kneitzel/runtime/WindowsX11Test.java#L30-L36) · Complete |

### Operate the WeirdX process

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| DISPLAY-01 | [LocalX11Server 174-225](../src/main/java/de/kneitzel/runtime/LocalX11Server.java#L174-L225) | [LocalX11ServerTest 50-80](../src/test/java/de/kneitzel/runtime/LocalX11ServerTest.java#L50-L80) · Complete |
| DISPLAY-02 | [X11Keyboard 52-95](../src/main/java/de/kneitzel/runtime/X11Keyboard.java#L52-L95) | [X11KeyboardTest 33-58](../src/test/java/de/kneitzel/runtime/X11KeyboardTest.java#L33-L58) · Complete |
| DISPLAY-03 | [LocalX11Server 243-274](../src/main/java/de/kneitzel/runtime/LocalX11Server.java#L243-L274) | [X11KeyboardTest 66-78](../src/test/java/de/kneitzel/runtime/X11KeyboardTest.java#L66-L78) · Complete |

### Separate local input from target layout

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| KEYS-01 | [SessionKeyboard 196-246](../src/main/java/de/kneitzel/input/SessionKeyboard.java#L196-L246) | [SessionKeyboardTest 25-42](../src/test/java/de/kneitzel/input/SessionKeyboardTest.java#L25-L42) · Complete |
| KEYS-02 | [SessionKeyboard 176-232](../src/main/java/de/kneitzel/input/SessionKeyboard.java#L176-L232) | [SessionKeyboardTest 78-88](../src/test/java/de/kneitzel/input/SessionKeyboardTest.java#L78-L88) · Complete |
| KEYS-03 | [RdpKeyboard 74-99](../src/main/java/de/kneitzel/ui/RdpKeyboard.java#L74-L99) | [RdpKeyboardTest 55-78](../src/test/java/de/kneitzel/ui/RdpKeyboardTest.java#L55-L78) · Complete |

### Connect an RDP or VNC desktop

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| DESKTOP-01 | [JschTransport 185-209](../src/main/java/de/kneitzel/runtime/JschTransport.java#L185-L209) | [SshIntegrationTest 330-355](../src/test/java/de/kneitzel/SshIntegrationTest.java#L330-L355) · Complete |
| DESKTOP-02 | [RdpSessionView 166-244](../src/main/java/de/kneitzel/ui/RdpSessionView.java#L166-L244) | [AppLifecycleTest 498-552](../src/test/java/de/kneitzel/AppLifecycleTest.java#L498-L552) · Complete |
| DESKTOP-03 | [VncConnection 268-289](../src/main/java/de/kneitzel/runtime/VncConnection.java#L268-L289) | [VncConnectionTest 27-70](../src/test/java/de/kneitzel/runtime/VncConnectionTest.java#L27-L70) · Complete |
| DESKTOP-04 | [RdpSessionView 166-273](../src/main/java/de/kneitzel/ui/RdpSessionView.java#L166-L273) | **Complete** · [Cross-project test](https://github.com/kneitzel/NeitzelLib/blob/5c51be314c17b933e9158c4c9686829292bfbe32/rdp/src/test/java/de/neitzel/rdp/SecureTransportTest.java#L195-L214) · [RoutedIdentity](../src/test/java/de/kneitzel/RoutedIdentity.java) (aeb4b02, Linux ARM64, Temurin 25, JavaFX 27.0.1.1, Xvfb, isolated test CA and loopback peers) · Through the SSH lease the wrong SAN produced the certificate error without sign-in or application bytes. The matching SAN reached the first authentication byte. |

### Open and close an IP-KVM console

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| KVM-01 | [KvmEndpoint](../src/main/java/de/kneitzel/model/KvmEndpoint.java) | [RepositoryTest 305-327](../src/test/java/de/kneitzel/RepositoryTest.java#L305-L327) · Complete |
| KVM-02 | [SSHAutoConnect 838-913](../src/main/java/de/kneitzel/SSHAutoConnect.java#L838-L913) | [AppLifecycleTest 1319-1356](../src/test/java/de/kneitzel/AppLifecycleTest.java#L1319-L1356) · Complete |
| KVM-03 | [KvmSessionView 137-170](../src/main/java/de/kneitzel/ui/KvmSessionView.java#L137-L170) | **Complete** · [PackagedKvmCheck](../src/test/java/de/kneitzel/PackagedKvmCheck.java) (aeb4b02, macOS 27.2.1 ARM64, isolated copy of app image 1.1.3, bundled CEFFX, loopback HTTP) · A and B started signed out. Reloads kept distinct session markers. Reopening A started signed out and left B intact. Three close callbacks released all three native context handles before Quit. |

### Arrange sessions, read notices and quit

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| WORKSPACE-01 | [SSHAutoConnect 471-503](../src/main/java/de/kneitzel/SSHAutoConnect.java#L471-L503) | [AppLifecycleTest 615-668](../src/test/java/de/kneitzel/AppLifecycleTest.java#L615-L668) · Complete |
| WORKSPACE-02 | [AboutWindow 48-89](../src/main/java/de/kneitzel/AboutWindow.java#L48-L89) | [AppLifecycleTest 193-213](../src/test/java/de/kneitzel/AppLifecycleTest.java#L193-L213) · Complete |
| WORKSPACE-03 | [SSHAutoConnect 390-434](../src/main/java/de/kneitzel/SSHAutoConnect.java#L390-L434) | [AppLifecycleTest 1377-1380](../src/test/java/de/kneitzel/AppLifecycleTest.java#L1377-L1380) · Complete |
| WORKSPACE-04 | [AboutWindow 48-62](../src/main/java/de/kneitzel/AboutWindow.java#L48-L62) | **Partial** · [aboutClipboardResult](../src/test/java/de/kneitzel/AppLifecycleTest.java) (aeb4b02, Linux ARM64, Temurin 25, JavaFX 27.0.1.1, Xvfb with Openbox) · Native Help navigation opened About. The clipboard matched all four lines and the success label. When the clipboard rejected the second write, the label changed to `Clipboard unavailable.` The sentinel stayed unchanged. Repeat on the supported desktops, including the macOS system menu. |

### Distinguish launcher, browser and optional display checks

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| PACKAGE-01 | [Launcher](../src/main/java/de/kneitzel/Launcher.java) | [.github/scripts/smoke-launcher.py 10-39](../.github/scripts/smoke-launcher.py#L10-L39) · Complete |
| PACKAGE-02 | [CefRuntime 191-254](../src/main/java/de/kneitzel/ui/CefRuntime.java#L191-L254) | [.github/scripts/KvmPackageSmoke.java 93-154](../.github/scripts/KvmPackageSmoke.java#L93-L154) · Complete |
| PACKAGE-03 | [LocalX11Server 98-131](../src/main/java/de/kneitzel/runtime/LocalX11Server.java#L98-L131) | [LocalX11ServerTest 50-80](../src/test/java/de/kneitzel/runtime/LocalX11ServerTest.java#L50-L80) · Complete |

## Remaining checks

| Outcome | Kind | Functional | Environment | Evidence | Steps | Acceptance | Automation | Release |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| DRAG-02/A | PLATFORM_TEST | Partial | Linux x64, Windows x64, macOS ARM64 | Linux ARM64 delayed read passed with direct shutdown. macOS ARM64 loopback preparation and docked tab closure passed | [Run desktop checks](OPERATIONS.md#run-desktop-checks) | Read all eight bytes after tab close, original intact, snapshot removed on Quit | automated | review |
| WORKSPACE-04/A | PLATFORM_TEST | Complete | Linux x64, Windows x64, macOS ARM64 | Linux ARM64 native success and simulated refusal passed | [Run desktop checks](OPERATIONS.md#run-desktop-checks) | Four exact lines on success, error and unchanged sentinel on refusal | automated | review |
