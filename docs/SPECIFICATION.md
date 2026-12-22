# SSHAutoConnect · Specification

[User guide](USER_GUIDE.md) · [Operations and troubleshooting](OPERATIONS.md) · [Development](DEVELOPMENT.md) · [Verification](VERIFICATION.md) · [Overview](README.md)

Rule IDs connect the expected behavior with the corresponding checks.

## Contents

[Architecture decisions](#architecture-decisions) · [Requirements](#functional-specification)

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

## Architecture decisions

| Decision | Reason | Consequence |
| --- | --- | --- |
| Versioned local profiles | Existing installations need a recoverable upgrade. | Migration can be reviewed before replacing a file. |
| Separate session adapters | SSH, direct desktops and web consoles use different authentication and routes. | Closing a dependent route affects only the sessions that use it. |
| Staged external file drags | A receiver may start reading after the source tab closes. | Exported snapshots require application-level cleanup. |
| Optional private display | X11 applications may use an existing server or a separate backend. | The managed process has an explicit lifecycle and its own checks. |

## Functional specification

### Profiles

**Create, migrate and recover profiles**

A profile groups the endpoints for a working session. Operators must be able to review migrated settings and recover the original configuration after an unsuccessful change.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| PROFILE-01 | Load a version-one document and save it successfully. | Load upgrades in memory and leaves the original bytes alone. Save writes the current schema. |
| PROFILE-02 | Read a legacy record containing start and stop commands. | Review retains both command names and a single start assignment. The original is unchanged and the new JSON excludes the plaintext password. |
| PROFILE-03 | Load malformed JSON, then try saving through the same repository. | Load and save both fail and the malformed bytes remain intact. |
| PROFILE-04 | Fail the final replacement of a valid configuration. | The previous document survives and the temporary file is removed. |
| PROFILE-05 | Try duplicate profile names, an unknown assigned command and duplicate local mapping ports separately. | Validation rejects each candidate before persistence. |

### Identity

**Recognize a server and choose credential storage**

Connecting to the intended host and deciding where to keep credentials are separate choices. Unexpected identities need an explicit response before continuing.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| IDENTITY-01 | Decline a previously unknown SSH host in a fresh fixture. | The connection fails without creating a trust file. |
| IDENTITY-02 | Present a different key at a previously accepted endpoint. | Connection fails without offering ordinary first-use acceptance. |
| IDENTITY-03 | Protect the same credentials twice and attempt decryption under a different target ID. | The nonces differ. The wrong target cannot decrypt the saved envelope. |
| IDENTITY-04 | Lose the existing key and try to replace an encrypted envelope silently. | The operation fails without creating a replacement key. |

### Connections

**Connect, inspect mappings and resume setup**

A profile can manage multiple targets. Operators need to inspect connection and mapping state and resume setup after a failed step.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| SSH-01 | Start a configured mapping against the fixture and exchange bytes. | The local client receives the forwarded payload. |
| SSH-02 | A required session preparation fails before mapping setup. | Mapping creation is skipped. A successful retry reaches connected state. |
| SSH-03 | Only the second of two mappings fails on first setup. Retry it. | Both finish active. The first is installed once and successful preparation is not repeated. |
| SSH-04 | A required command fails after a tunnel starts. Retry setup. | The partly connected session retains its tunnel and proceeds with incomplete commands. |

### Commands

**Run commands and disconnect deliberately**

Named commands belong to a target. Starting a command and ending the connection must have predictable consequences for the running session.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| COMMAND-01 | A best-effort command fails during setup and the user invokes retry. | Connection stays complete and the optional command is not run twice. |
| COMMAND-02 | Edit a command during a partly connected session and run manually. | The session uses its captured command and tracked setup remains incomplete until retry. |
| COMMAND-03 | Let a timed command exceed its deadline on a POSIX fixture. | The result is unconfirmed and a subsequent command still succeeds. |
| COMMAND-04 | Disconnect with slow cleanup and a one-second budget. | The fixture disconnects within its three-second observation window. |

### Navigation

**Browse independent local and SFTP locations**

A file window shows a particular local or remote location. Navigation in one location should leave the other available for comparison and transfer.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| FILES-01 | Wait with a file change queued behind active work and submit folder reads. | Navigation completes before the waiting change, which can run afterwards. |
| FILES-02 | Lose the SSH session, reconnect, refresh, then deliberately disconnect. | Remote browsers recover after reconnect and the local browser remains after disconnect. |

### Transfers

**Copy, move, publish and recover files**

A file operation must produce a recognizable destination or a recoverable failure. Conflicts and incomplete work must be visible before a source is discarded.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| TRANSFER-01 | Move several colliding files and choose overwrite, skip and cancellation in order. | The completed move persists. The skipped and cancelled sources and existing destinations survive. |
| TRANSFER-02 | Attempt to copy a tree into its own child. | The operation fails without recurring into a new nested tree. |
| TRANSFER-03 | Create a new local file from staging while another file already occupies the destination. | Exclusive publication refuses replacement and preserves the existing content. |
| TRANSFER-04 | Compare a rejected remote replacement with a lost publication acknowledgement. | The first leaves the original file. The second reports unconfirmed even though the fixture has the replacement. |

### Drag

**Move files across windows and export a snapshot**

A drag can hand files to another window or process. A prepared export needs a lifetime that lets the recipient finish reading after the source view closes.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| DRAG-01 | Compare same-location and cross-location drag defaults and apply an explicit modifier. | The modifier selects the requested action, with copy winning if both modifiers are set. |
| DRAG-02 | Complete preparation, offer the snapshot and close the original tab. | An external reader can continue reading its copy until coordinated application shutdown. |

### Shell

**Open embedded and external terminals**

A terminal lets the operator work interactively with a target. The operator must be able to tell which connection owns the shell.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| SHELL-01 | Open two shells without X11 and close the first. | The SSH connection and the second interactive shell remain usable. |
| SHELL-02 | Pass a private key path containing spaces and a host argument to the external command builder. | The identity path stays one argument and the destination follows the argument delimiter. |
| SHELL-03 | Send committed text followed by Control+C and a left arrow through the terminal widget. | The recording connector receives one UTF-8 result and the expected control and arrow bytes. |

### Forwarding

**Choose ordinary or independent X11 terminals**

An X11 application needs a display and a route to it. An independent terminal can have a different lifetime from the main connection.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| X11-01 | No profile display backend is available when forwarding is requested. | A diagnostic remains visible and the fallback shell is usable. |
| X11-02 | Probe an absent display in Automatic mode and then an authorization failure. | Only confirmed absence permits opted-in private fallback. The selected trust is retained and errors propagate. |
| X11-03 | Request forwarding on two normal terminals using the same prepared private backend. | The fixture observes the same forwarded authorization and the second shell still responds after the first closes. |
| X11-04 | Resolve the Windows local display from override, environment or fallback. | An override takes priority and the fixture rejects a nonlocal address. |

### Private-display

**Operate the WeirdX process**

A managed private display runs as a separate process. Operators need a predictable start, failure and shutdown sequence for that process.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| DISPLAY-01 | Start the standalone JAR with a keyboard policy, connect locally and close. | The server runs in a distinct process with the host Java executable, accepts the authorized setup and exits on closure. |
| DISPLAY-02 | Serialize the resolved keyboard policy containing text and chord rules. | The binary record contains the expected layout flags, modifiers and output kinds without trailing bytes. |
| DISPLAY-03 | Use a launcher that cannot acknowledge non-default keyboard settings. | Startup reports a keyboard-specific incompatibility for configured input. Default settings use the original failure path. |

### Keyboard

**Separate local input from target layout**

The local keyboard and remote layout can differ. The selected mapping should make typed characters and control keys predictable for the target.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| KEYS-01 | Deliver composed input followed by the corresponding typed event. | The committed sequence appears only once. |
| KEYS-02 | Hold a modifier across translated keys and lose focus. | The test releases the held keys and modifier in the expected order. |
| KEYS-03 | Use Option+L with Unicode available, then force target keys on German and US Windows layouts. | The Unicode path sends @. Target-key paths use distinct German and US key sequences. |

### Desktop

**Connect an RDP or VNC desktop**

A desktop session can be direct or depend on an SSH route. Its identity and lifetime must follow the actual endpoint and transport.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| DESKTOP-01 | Open two SSH desktop forwards and release the first. | Each has a distinct loopback listener. The second still relays data. |
| DESKTOP-02 | Attempt direct RDP without an SSH target and override the keyboard layout. | The attempt reaches a local RDP peer and the stored layout is preserved. |
| DESKTOP-03 | Cancel VNC before the server greeting or while the route is pending. | The open connection and forward close or the pending route is cancelled, finishing disconnected. |
| DESKTOP-04 | Present an RDP certificate with the wrong server name over an SSH route. | The attempt rejects the name mismatch before Windows sign-in. |

### Consoles

**Open and close an IP-KVM console**

A device console has its own authentication and browser state. Closing a console must release the correct session independently of other tabs.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| KVM-01 | Save multiple supported console URLs in a profile without SSH. | Reload retains the endpoints and explicit port. Unsupported URLs fail validation. |
| KVM-02 | Add two endpoints and switch to that profile. | Each device offers an Open control while the profile has no SSH connect action. |
| KVM-03 | Open two consoles for a test endpoint. | Each has its own request context and sign-in state. |

### Workspace

**Arrange sessions, read notices and quit**

Operators arrange multiple sessions and inspect support information. Hiding a window, closing a tab and quitting the application have different effects.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| WORKSPACE-01 | Preview a split, cancel it and then split the active group twice. | The cancelled preview leaves a single group. The resulting nested groups preserve the original content. |
| WORKSPACE-02 | Invoke About through the application's Help action. | A window shows the local project license, third-party notices and resolved Java version. |
| WORKSPACE-03 | Request tray-only startup without an available tray backend. | The main stage remains visible. |
| WORKSPACE-04 | Copy the system report when the desktop clipboard is unavailable. | The System tab indicates failure when clipboard publication returns false. |

### Package

**Distinguish launcher, browser and optional display checks**

A packaged installation must identify which functions are available. Launching the application alone cannot establish that its browser and optional display work.

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| PACKAGE-01 | Run a newly packaged application through the launcher smoke check with an isolated home. | The process stays alive for the ten-second observation window. |
| PACKAGE-02 | Run the packaged browser fixture with two synthetic consoles. | Both confirm decoded frames and helper processes terminate after shutdown. |
| PACKAGE-03 | Configure a test image with a standalone WeirdX JAR in the application library directory. | Discovery selects the JAR beside the application and the fixture starts a separate JVM. |
