# SSH Auto Connect developer guide

Use the [product handbook](README.md#tasks-and-contracts) to trace a rule into source and tests.
Start with the [user workflows](user-guide.md), [source map](../README.md#code-map)
and [project instructions](../AGENTS.md). The application is a JavaFX desktop
client. It owns profile data, session coordination and views. NeitzelLib
provides docking, component bindings, application directories, tray support
and the RDP stack. JediTermFX supplies terminal emulation. The
[dependency inventory](../THIRD-PARTY-LICENSES.md) records shipped components.

## Build and run

Use JDK 25 with a graphical session. From the project root run

```sh
java scripts/Build.java clean verify
./mvnw -Dmaven.repo.local=.build/maven-repository javafx:run
```

On headless Linux prefix the build with `xvfb-run`. The [build driver](../scripts/Build.java)
selects an isolated cache, locks snapshot preparation and invokes the wrapper.
For a released NeitzelLib it resolves published artifacts. Snapshot builds pin
the source revision in the [POM](../pom.xml). Use the same cache for IDE
imports. For a fast edit cycle run `java scripts/Build.java test` or restrict
Surefire with `-Dtest=FileQueueTest,FileOperationsTest,AppLifecycleTest`.
Generate private API documentation with
`java scripts/Build.java javadoc:javadoc -Dshow=private`. Check warnings
separately from the exit status. Annotation processing and Javadoc do not
always expose the same constructors.

The normal package lifecycle stages jars, notices and a bundled runtime below
`target/app`. [PackageCef](../scripts/PackageCef.java) verifies checksums, installs
the host-specific Chromium runtime and native bridge, and records their versions.
On macOS this includes compiling the pinned patched bridge and ad hoc signing
the bundle. A Java-only build with `-Djpackage.skip=true` does not exercise this
path. See [platform launchers and packaging](../README.md#tray-and-distribution).
Run the [launcher smoke test](../.github/scripts/smoke-launcher.py) with the
absolute path to the executable. It uses a temporary home and checks that
the process survives startup for ten seconds. It does not drive the widgets.

## Application lifecycle

1. [Launcher](../src/main/java/de/kneitzel/Launcher.java) prepares the browser
   runtime and starts [SSHAutoConnect](../src/main/java/de/kneitzel/SSHAutoConnect.java).
   The production constructor supplies storage, trust, tray and SSH services.
   The injectable constructor lets tests substitute an isolated repository,
   credential store and transport.
2. `start` loads [MainShell.fxml](../src/main/resources/de/kneitzel/ui/MainShell.fxml),
   installs the profile sidebar, menus, footer and one docking manager, then
   loads configuration off the FX thread. Recovery and migration prevent
   ordinary connects. Once ready, the app installs tray support and starts
   eligible SSH profiles.
3. Application maps and JavaFX controls belong to the FX thread. Worker results
   return through `Platform.runLater`. A target ID can outlive a connection
   attempt. Check coordinator identity as well as ID before accepting a late
   result. `refresh` projects snapshots into the selected profile, updates
   routed desktop availability and reconciles every file browser.
4. Closing the main window can hide it to the tray. Explicit Quit resolves
   drafts, asks the manager to close tabs, waits for session cleanup within
   the configured budget, shuts down the embedded browser and exits.
   `stop` is the fallback cleanup path. Keep close actions idempotent and
   detach listeners, timers, helpers and pending futures.

## Configuration and trust

[AppConfig](../src/main/java/de/kneitzel/model/AppConfig.java) is the Gson root.
A Profile owns zero or one SSH target in its historical targets array, named
desktop endpoints and KVM endpoints. The profile ID identifies the editor,
the target ID identifies connection state and credentials, and endpoint IDs
identify devices. A display-name change must retain those IDs.

[ConfigurationRepository](../src/main/java/de/kneitzel/config/ConfigurationRepository.java)
checks persisted identities before upgrading older schemas in memory. An invalid
document blocks replacement. A successful save validates and atomically
publishes the new document. [Configurations](../src/main/java/de/kneitzel/config/Configurations.java)
owns validation and detached copies. [LegacyMigration](../src/main/java/de/kneitzel/config/LegacyMigration.java)
returns a review proposal and transient credentials. Do not write to the legacy
file. New optional settings must have sensible field initializers for omitted
JSON. Use a migration for incompatible changes.

| Schema 4 setting | Meaning |
| --- | --- |
| `maxTransfers` | Integer 1–16, default 3. Applied after load or successful settings save. |
| `fileRoots` | Non-empty ordered list of native absolute directories and the case-sensitive shortcuts Home, Drives and Computer. Initial defaults depend on the host. |
| `cleanupTimeoutSeconds` | Overall disconnect deadline, 1–3600 seconds, default 60. |
| `keyboardSource`, `terminalOptionAsMeta`, `keyboardRuleSets`, `defaultKeyboardRuleSetId` | Source mapping and inherited rule selection. A null reference inherits. An empty endpoint reference selects built-in behaviour. |

[SshConfigForm](../src/main/java/de/kneitzel/ui/SshConfigForm.java) uses a fixed
NeitzelLib Component model and a mutable draft. Editor instances are reused to
bound retention. Profile-specific tabs are attached for editing and removed
on release. Clear secret controls. Never log the JSON, passwords, passphrases
or remote command credentials. [CredentialProtection](../src/main/java/de/kneitzel/security/CredentialProtection.java)
uses authenticated encryption bound to the target identity. NativeKeyStore
supplies key material. [VerifiedHostKeys](../src/main/java/de/kneitzel/runtime/VerifiedHostKeys.java)
handles SSH trust independently from RDP certificate decisions.

## SSH, commands and tunnels

[TargetCoordinator](../src/main/java/de/kneitzel/runtime/TargetCoordinator.java)
captures settings for one connection. It publishes immutable snapshots with
the state, busy and transfer flags, forwarding results, command outcomes and
X11 status. A usable transport can be partly connected. Keep setup failures
separate from transport loss. A retry resumes required work. A reconnect
creates a fresh coordinator in the application.

[SshTransport](../src/main/java/de/kneitzel/runtime/SshTransport.java) is the
test seam. [JschTransport](../src/main/java/de/kneitzel/runtime/JschTransport.java)
owns the authenticated session. Shell, execution and SFTP channels have separate
lifetimes. Configured forwards bind loopback ports. A routed desktop acquires
its own temporary DesktopForward lease. Discard a lease or shell that finishes
opening after its creating session closes.

Setup and cleanup use ordered CommandAssignments. Required failures gate
dependent setup. Track attempted mappings separately from active ones so
cleanup can cover partially started resources. Cancellation, deadline expiry
and channel loss can leave a command's remote result unknown. Never infer
remote rollback from local channel closure. The connection poller detects
loss and changes in the X11 backend. Explicit disconnect marks the target
unavailable before collecting dependent tabs and closing the transport.

## File windows and docking

The main profile sidebar is outside the sessions area. A single manager owns
main and floating tab groups. Open sessions with a unique DockableId unless
the view is deliberately reusable. `openFiles` specifies floating bounds.
`splitTarget` resolves the current group, checks eligibility, and delegates
to the manager. The library owns header dragging, insertion, four-edge hit
testing, the preview frame, dividers and pruning empty groups. It retains
the same content while moving it. Close and discard callbacks own resource
release. Never infer a close from a temporary change to a node's scene.

[FilesView](../src/main/java/de/kneitzel/ui/FilesView.java) loads
[FilesView.fxml](../src/main/resources/de/kneitzel/ui/FilesView.fxml) and
[files.css](../src/main/resources/de/kneitzel/ui/files.css). A Place combines
a label, initial path and optional coordinator. A null local path represents
Computer. A null SSH path asks for the login directory. FileLocation represents
a resolved address. RemoteDirectory carries the immutable listing for either
backend. FileEntry has name, kind, size and optional modification instant.

- Navigation cancels the previous request. A result can update the view only
  while its request remains registered and current. Tree nodes independently
  track expansion reads. Known ancestors can be shown without enumerating
  every sibling. A successful refresh reconciles removed branches.
- The list owns the shared selection. The icon view virtualizes rows of tiles.
  [FileIcons](../src/main/java/de/kneitzel/ui/FileIcons.java) builds original
  JavaFX path graphics per cell. Add a suffix and badge there, and check both
  sizes and selection contrast.
- `places` follows a target's stable ID across loss and reconnect. It cancels
  obsolete reads, disables the previous contents, and reloads the last address
  on a fresh coordinator. Deliberate disconnect uses the current target ID of
  each tab. A tab switched to local storage survives.
- [FileActions](../src/main/java/de/kneitzel/ui/FileActions.java) owns the
  application clipboard, submits operations, displays conflict decisions
  on the FX thread and reconciles affected views. A closed owner cancels its
  batches. Navigating away does not retarget an operation.

### Native file drags

[FileDrag](../src/main/java/de/kneitzel/ui/FileDrag.java) starts a JavaFX
dragboard from a row or tile. A random identifier matches the current in-memory
selection across scenes. Local selections also supply native files. An SFTP
drag exposes no server address or session object. A foreign file list enters
as a copy. An expired private identifier is rejected.

Only the OS-selected scene receives drag events. Hovering over a picked tab
header selects it. Walk up the picked node's parents to resolve a folder.
Negotiate one mode on drag-over and show the destination in a mouse-transparent
label. [DragModifiers](../src/main/java/de/kneitzel/ui/DragModifiers.java)
reads the copy and move flags through JNA because JavaFX supplies a proposed
transfer mode without the keys. It uses CoreGraphics, User32 or GTK 3 and
falls back to the flags at drag detection if unavailable. Only a drop on the
advertised folder submits a batch. Never delete sources on drag-done. An
external receiver may handle the supplied paths itself. Consume the internal
gesture when the drop is accepted. Refresh after the batch settles, evict
inactive source branches on moves and let the parent listing rediscover
anything left behind by a skipped conflict. A browser inside the affected
tree walks from its parent down the surviving components. Pending navigation
finishes before deciding whether the new directory needs an update.

[ExportButton](../src/main/java/de/kneitzel/ui/ExportButton.java) starts
[FileExport](../src/main/java/de/kneitzel/runtime/FileExport.java) explicitly
because a native file list needs existing paths. A regular SFTP drag should
never prefetch a directory. The shared queue copies into a fresh temporary
directory. Only a successful batch enables a copy-only drag. Discard unused
snapshots on selection changes, wait for writers before removing the tree and
retain offered files until shutdown for asynchronous consumers. Cleanup
does not follow symbolic links.

## Scheduling and file integrity

[FileQueue](../src/main/java/de/kneitzel/runtime/FileQueue.java) is shared by
all application coordinators and local file windows. Standalone coordinator
constructors use a private one-slot queue for callers without an application.
Admission is synchronized and FIFO within two classes. Directory display reads
precede mutations. With all ordinary slots occupied by changes, one extra read
can run. The overflow slot cannot admit a mutation. Jobs use virtual threads.
A lower limit takes effect as existing jobs finish. Completion callbacks run
outside the queue lock. [QueuePane](../src/main/java/de/kneitzel/ui/QueuePane.java)
samples the queue while attached and retains selection by job number. Terminal
history contains no cancellation closures.

[FileOperations](../src/main/java/de/kneitzel/runtime/FileOperations.java)
registers a TransferBatch with all affected transports and snapshots top-level
parents. A folder step enumerates one level and creates or merges its
destination. After releasing its slot it schedules children and combines their
futures. A post-order removal runs only after successful children. A skipped
or failed branch retains its source directory. Waiting on child work inside
a worker would deadlock at a concurrency of one.

[FileAccess](../src/main/java/de/kneitzel/runtime/FileAccess.java) owns the
channel for a single endpoint in a step. A relay needs two independent channels
and streams through the client. Never share a ChannelSftp across workers.
Session limits can therefore be lower than the configured number of operations.
Use literal components, distinguish JSch glob-aware paths from raw mkdir and
realpath arguments, reject unsupported types and compare canonical paths.
Two logins with matching SSH host keys and users are checked for aliases.
Revalidate scanned parents and the source before removal. These checks reduce
races but cannot provide a filesystem transaction. SFTP v3 metadata has
second-level timestamps and no portable inode identity.

[SftpFiles](../src/main/java/de/kneitzel/runtime/SftpFiles.java) implements
staging, length checks and publication. A new local name uses a link where
available, falling back to exclusive creation. Approved local replacement uses
an atomic move. Remote publication depends on the server's link and rename
extensions. Recheck the destination after approval. Treat a lost acknowledgement
as unconfirmed and preserve the source. Same-volume local moves to unused names
can use a native move. A recursive batch is not atomic. Do not retry mutations
automatically after reconnect.

The legacy single-file dialogs enter through `TargetCoordinator.transferFiles`
and share the same admission policy. Observer callbacks can finish out of
order. Use TransferUpdate indices to associate events. TransferBatch exposes
a copy of its completion future. Cancellation signals a shared token, withdraws
waiting steps and interrupts only the owning channels. UI prompts must remain
dismissible during disconnect and docking changes.

## Other session adapters

| Area | Entry points and invariants |
| --- | --- |
| Terminal | [SshTerminalView](../src/main/java/de/kneitzel/ui/SshTerminalView.java), SshTerminalWidget and SshTtyConnector coordinate JediTermFX, PTY dimensions, input and asynchronous shell close. TerminalLauncher starts external clients without passing stored credentials. |
| X11 | [ProfileX11](../src/main/java/de/kneitzel/runtime/ProfileX11.java) manages forwarding on ordinary shells. X11Terminal and X11Opening handle separate terminal attempts. PrivateX11Shell and PrivateDisplay coordinate SSHJ and the forwarded streams. [LocalX11Server](../src/main/java/de/kneitzel/runtime/LocalX11Server.java) starts the standalone WeirdX process over a private Unix-domain socket. WindowsX11 handles Windows system display checks. Preserve trust policy, cookie isolation, helper cleanup and fallback diagnostics. |
| Remote desktop | [RdpSessionView](../src/main/java/de/kneitzel/ui/RdpSessionView.java) owns attempts, certificate checks and the RDP surface. VncSessionView uses VncConnection and VncDesktopView. Close the route lease after cancellation, failure, disconnect or tab close. SessionFullScreen detaches a session when it needs a dedicated window. |
| IP-KVM | [KvmSessionView](../src/main/java/de/kneitzel/ui/KvmSessionView.java) owns the browser view. CefRuntime manages shared native state. Wait for individual browser cleanup before global shutdown. The shipped runtime has no Chromium sandbox. |
| Keyboard | [SessionKeyboard](../src/main/java/de/kneitzel/input/SessionKeyboard.java) and CommittedText interpret input once per session. RdpKeyboard maps target layouts. KeyboardRulesPane, KeyboardRuleDialog and KeyboardRulePreview edit and validate replacements. Check each surface for duplicate typed events and stuck modifiers. |

## Validation and extension checklist

- [RepositoryTest](../src/test/java/de/kneitzel/RepositoryTest.java) covers
  schema compatibility and file preferences. Test omitted fields, bad values,
  save failure and round trips for each new setting.
- [CoordinatorTest](../src/test/java/de/kneitzel/CoordinatorTest.java) exercises
  setup, retry and cleanup with a simulated transport.
  [SshIntegrationTest](../src/test/java/de/kneitzel/SshIntegrationTest.java)
  runs a loopback Apache SSHD server with synthetic credentials and isolated
  directories. Test late conflicts, literal special characters, interrupted
  channels and cleanup as well as successful transfers.
- [FileQueueTest](../src/test/java/de/kneitzel/runtime/FileQueueTest.java)
  uses latches for admission and cancellation. [FileOperationsTest](../src/test/java/de/kneitzel/runtime/FileOperationsTest.java)
  covers conflict choices, descendant protection and substituted parents.
  Keep a one-worker recursive case.
- [AppLifecycleTest](../src/test/java/de/kneitzel/AppLifecycleTest.java)
  loads production FXML, exercises actual JavaFX controls and dispatches
  synthetic pointer events across stages. [NativeDrop](../src/test/java/de/kneitzel/ui/NativeDrop.java)
  supplies a test-only dragboard peer to exercise native drop handling without
  using the desktop pasteboard. Inspect `target/qa` after the run.
  Also check native pointer capture, modifiers, external drops, HiDPI and
  multi-monitor placement manually on each target platform.
- For optional credentials, WeirdX, X11 integration and packaged browser
  checks, use the [build instructions](../README.md#tray-and-distribution)
  and [private display fixture](../prototypes/private-x11/README.md).
  Record which environments actually ran. A skipped fixture is not coverage.
- Review user guidance, code map, lifecycle Javadoc, changes and notices
  whenever behaviour or dependencies change. Keep previews separate from
  publication and follow the project's release workflow.
