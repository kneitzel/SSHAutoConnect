# SSH Auto Connect

JavaFX desktop manager for independent SSH profiles, local forwarding, named remote
commands, dockable local and SFTP file windows, embedded terminals, X11 forwarding, RDP and VNC desktops,
and browser-based IP-KVM consoles.
NeitzelLib supplies docking, FXML Component bindings, native configuration paths
and Open/Quit tray lifecycle.

The [product handbook](docs/README.md) connects procedures to the current
rules, code paths, recovery actions and regression tests. Start with the
[user guide](docs/USER_GUIDE.md#ssh-auto-connect-user-guide) for daily workflows and the
[developer guide](docs/DEVELOPMENT.md#ssh-auto-connect-developer-guide) for architecture, implementation
and verification.

Use JDK 25 to verify and package the app.

```sh
java scripts/Build.java clean verify
```

The build script resolves NeitzelLib 1.0.11 and JediTermFX 2.0.0 from Gitea
into the isolated `.build/maven-repository` cache. The package phase stages the pinned CEF and
CEFFX native files for the build host in the app image.
[Gitea Maven package registry](https://gitea.neitzel.de/konrad/-/packages?type=maven)
To use a different local cache, pass `-Dmaven.repo.local=/path/to/cache`.
You can invoke Maven directly with the same cache:

```sh
./mvnw -Dmaven.repo.local=.build/maven-repository javafx:run
```

Desktop tests need a display. On Linux use
`xvfb-run java scripts/Build.java clean verify`. The optional
native credential-store test creates and removes a synthetic keychain entry:

```sh
java scripts/Build.java verify -Dssh.native.credentials=true
```

Ordinary verification skips the native test, which requires an accessible OS
credential store. The SSH command timeout test uses POSIX shell commands and
is skipped on Windows. Surefire failures fail the build. SSH/SFTP integration
tests use temporary files and a loopback Apache SSHD server with synthetic credentials.

## Code map

Start with the path that matches the change. The entry points below connect user
actions to the code that owns their behavior and the tests that exercise it.

### Help and application information

**Help → About SSH Auto Connect** opens a non-modal window from the macOS
menu bar or the main window on Windows and Linux. The **System** tab copies
only the application version, Java and JavaFX versions, OS and architecture.

[SSHAutoConnect.java](src/main/java/de/kneitzel/SSHAutoConnect.java) owns
one [AboutWindow](src/main/java/de/kneitzel/AboutWindow.java) at a time.
The build bundles the [license](LICENSE.md) and
[third-party notices](THIRD-PARTY-LICENSES.md) for offline reading.
[AppLifecycleTest](src/test/java/de/kneitzel/AppLifecycleTest.java)
exercises the menu and checks the bundled texts.

### SSH connection lifecycle

- **Entry point.** [SSHAutoConnect.java](src/main/java/de/kneitzel/SSHAutoConnect.java)
  wires Connect, Retry and Disconnect in `start`. `connect` obtains credentials
  and starts the coordinator for the target ID. `disconnectTarget` closes views
  owned by that SSH target as part of disconnecting it.
- **Runtime.** [TargetCoordinator.java](src/main/java/de/kneitzel/runtime/TargetCoordinator.java)
  owns the session settings snapshot, setup state, command assignments and
  forwarding lifetimes. `retry` resumes incomplete setup while preserving
  successful work. `disconnect` cancels transfers, runs bounded cleanup and
  closes the transport. [JschTransport.java](src/main/java/de/kneitzel/runtime/JschTransport.java)
  handles SSH operations.
- **Checks.** [CoordinatorTest.java](src/test/java/de/kneitzel/CoordinatorTest.java)
  covers partial setup, retry and cleanup. The
  [disconnect scenario in AppLifecycleTest.java](src/test/java/de/kneitzel/AppLifecycleTest.java)
  checks which views close. See [Commands, partial connections and editing](#commands-partial-connections-and-editing)
  for the user-facing contract.

### Configuration and migration

- **Entry point.** [SSHAutoConnect.java](src/main/java/de/kneitzel/SSHAutoConnect.java)
  loads the configuration during startup and calls `saveConfiguration` before
  applying a saved edit. It asks for migration review when only the legacy file
  exists. [LegacyMigration.java](src/main/java/de/kneitzel/config/LegacyMigration.java)
  builds that proposal.
- **Persistence.** [AppConfig.java](src/main/java/de/kneitzel/model/AppConfig.java)
  defines the document and its schema version.
  [ConfigurationRepository.java](src/main/java/de/kneitzel/config/ConfigurationRepository.java)
  checks stored IDs and upgrades versioned JSON in memory on load. A save
  validates the candidate and atomically replaces the file. A load failure
  protects the existing file against overwrite.
  [Configurations.java](src/main/java/de/kneitzel/config/Configurations.java)
  defines document validation.
- **Checks.** [RepositoryTest.java](src/test/java/de/kneitzel/RepositoryTest.java)
  covers migration, identity preservation and malformed-file recovery.
  [AppLifecycleTest.java](src/test/java/de/kneitzel/AppLifecycleTest.java) covers
  saving and cancelling editor drafts. See [Configuration and first run](#configuration-and-first-run)
  for the user-facing contract.

### SFTP transfers

- **Entry point.** `openSelectedFiles` in
  [SSHAutoConnect.java](src/main/java/de/kneitzel/SSHAutoConnect.java) opens the
  dockable file browser. [FilesView.java](src/main/java/de/kneitzel/ui/FilesView.java)
  owns the location selector, directory tree and selection. Its `places`
  method reconciles live sessions by stable target ID.
  [FileActions](src/main/java/de/kneitzel/ui/FileActions.java) coordinates
  the internal clipboard, conflict prompts and batch lifetime.
  [DirectoryListing](src/main/java/de/kneitzel/runtime/DirectoryListing.java) handles
  queued local reads. Remote requests are bound to their original transport.
- **Runtime.** `transferFiles` in
  [TargetCoordinator.java](src/main/java/de/kneitzel/runtime/TargetCoordinator.java)
  submits individual items to the application-wide [FileQueue](src/main/java/de/kneitzel/runtime/FileQueue.java). The single-file Upload and
  Download dialogs use the same queue. `transferFile` in
  [JschTransport.java](src/main/java/de/kneitzel/runtime/JschTransport.java)
  delegates to [SftpFiles.java](src/main/java/de/kneitzel/runtime/SftpFiles.java),
  which stages and publishes files. The coordinator reports unconfirmed remote
  publication separately from a failed transfer.
- **Recursive operations.** [FileOperations](src/main/java/de/kneitzel/runtime/FileOperations.java)
  schedules one level at a time. [FileAccess](src/main/java/de/kneitzel/runtime/FileAccess.java)
  opens independent channels and streams between endpoints. A skipped or failed
  child prevents removal of its source directory.
- **Checks.** [SshIntegrationTest.java](src/test/java/de/kneitzel/SshIntegrationTest.java)
  exercises overwrite, cancellation and publication outcomes against loopback
  SSH. [AppLifecycleTest.java](src/test/java/de/kneitzel/AppLifecycleTest.java)
  covers the Files view across docking, cancellation and reopening. See the
  [SFTP user guide](#sftp-file-transfers) for the transfer contract.

## Configuration and first run

Configuration is a versioned `config.json` in the native application directory:

| Platform | Directory |
| --- | --- |
| macOS | `~/Library/Application Support/SSHAutoConnect` |
| Windows | `%APPDATA%/SSHAutoConnect`, with the user's roaming-directory fallback |
| Linux | `$XDG_CONFIG_HOME/SSHAutoConnect` or `~/.config/SSHAutoConnect` |

Create a profile and use **Enable SSH target** if it needs SSH. The
**Desktop endpoints** tab stores named RDP and VNC settings. RDP can connect
directly or through the profile's SSH target and can use a separate Windows
certificate name. VNC uses the profile's SSH target. A profile containing only
direct RDP or KVM endpoints needs no SSH target. In **KVM endpoints**, store
each device’s name and HTTP or HTTPS address, including an explicit port if
the device uses one. The editor checks the URL format when saving. The **X11** tab stores the local
display backend, display and xauth overrides, and forwarding trust settings.

**Connection** shows the profile's SSH and X11 states and the associated
diagnostic. Expand **Connection details** to inspect or copy the SSH setup,
forwarding and command results. The **Devices** group lists the endpoints
configured for the selected profile. SSH file transfers and the external
terminal are available under **SSH tools → More**.

Versions 1–3 open in memory with their original IDs, mappings, commands,
desktop endpoints and saved credentials. Versions 1 and 2 migrate to
**System display**. Version 3 keeps its saved backend. A successful save
writes version 4. Renaming a profile, target or endpoint preserves its ID.

Choose the active local keyboard input source in **Application settings**.
For RDP, set the Windows layout in each desktop endpoint. **Previous
behavior** keeps the original suggestion based on the application language.
The RDP tab shows the effective layout and offers a temporary override before
sign-in. New tabs use the latest saved settings. In the **X11** tab, select
the initial virtual layout for the integrated display.

Use **Application settings → Keyboard rule sets** to record a local shortcut
and replace it with text or with a target key and modifiers. Select a preview
destination to see the available outputs and to check the selected RDP layout.
RDP previews show both Unicode and target keys when the server’s capability
is unknown. Set a default in Application settings, then choose a set or
**Built-in behavior** in an individual desktop endpoint or the profile’s
**Keyboard** tab. Open sessions keep the rules they started with.

Use **Connect** for SSH. Multiple SSH profiles can connect concurrently.
Configured mappings bind to local loopback and connect to the remote host's
localhost. Desktop forwarding leases are separate loopback listeners on
automatically allocated ports. Auto-connect runs at startup with no automatic retry.

If `~/.sshAutoConnect-configs.json` exists and no new configuration exists, review
its entries before accepting migration. Correct or explicitly exclude each invalid
entry. Existing passwords default to session-only use; encrypted saving is opt-in.
Imported command names are `Start 1:`, `Stop 1:`, etc., using mapping order. Start
commands retain their before-forwarding assignment; Stop commands initially have
no event assignments because the old application never executed them.

Migration never modifies the old file, which still contains its original plaintext
passwords. Quit can discard an unaccepted review. An existing new-format file wins;
invalid/unsupported configuration opens recovery mode without connections or
saving over it. Correct that file externally and restart. Saves validate and
atomically replace the document; failures preserve the previous document.

## Credentials and server identity

Unknown server keys require fingerprint confirmation before writing to
`~/.ssh/known_hosts`. Changed keys are blocked; verify and correct them deliberately
outside the ordinary Connect flow. External terminals use their own SSH client.

Password and private-key-passphrase persistence is optional per target. Saved
credentials use AES-256-GCM with target identity as authenticated data and a fresh
nonce. Encryption keys are held in the OS credential store through java-keyring;
there is no file-based key fallback. Otherwise credentials remain in application
memory. An unavailable store leaves ciphertext intact and permits session-only
entry. Moving configuration to another machine requires re-entering credentials.
Replacing credentials whose original key is missing requires confirmation.

OS credential-store protection follows the platform's user/session and application
identity rules. The macOS package build uses ad hoc signing. Developer ID signing,
notarization and a production distribution identity remain outside these scripts.

## Commands, partial connections and editing

Commands have names, remote shell text and a timeout (30 seconds by default).
Every command can run manually over an existing SSH session. Event assignments are
optional, ordered, and choose Required or Best effort (default):

- Per target: after SSH connected, before SSH disconnected.
- Per mapping: before/after starting forwarding, before/after stopping forwarding.

A required preparation failure skips its guarded setup. A required after-forwarding
failure retains the tunnel but marks setup incomplete. Unrelated mappings remain
usable. The UI distinguishes Not connected, Partly connected and Connected, with
per-mapping results and bounded command output. Best-effort failures warn without
changing an otherwise complete connection's status.

Retry failed setup resumes incomplete required steps and failed forwarding without
repeating successful work. Full reconnect reruns the configured lifecycle. Manual
command execution does not repair tracked setup status. Cancel, timeout or lost
SSH leave the remote outcome unconfirmed; closing a channel cannot prove the
remote process stopped. No command is retried automatically.

Cleanup events run for mappings whose startup was attempted, even when forwarding
failed. Cleanup errors do not veto disconnect. The overall cleanup deadline defaults
to 60 seconds; remaining commands are skipped at expiry and local resources close.
Failed cleanup appears in results and logs. Commands must terminate without
interactive input; start services in the background.

Editors use drafts. Cancel discards edits; Save affects the next connection and
offers reconnect. Active sessions retain their command/settings snapshot, including
for manual Run and cleanup. The Component's presentation model stays fixed; editor
instances are reused to bound NeitzelLib's model-cache retention by peak editor
count. Runtime state and plaintext credentials are not part of that draft model.

## Arranging the workspace

Drag a **tab header** into the centre of another group to join its tabs,
or to the left, right, top or bottom of its content to split the group.
The blue frame previews the placement. Grey means no change. Move into
the tab strip to reorder tabs. Press Escape before releasing to cancel.
Drag dividers to resize, and split a group again to nest layouts.

**View → Split Right** and **Split Down** move the active tab out of a
multi-tab group. Right-click a tab for the other directions, floating
and return actions. The Connection tab stays in the main window.
Sessions keep running when their layout changes.

File windows open staggered on the main display. Drag the tab header, even
when there is just one tab, to another file window or the main workspace.
Drop in the centre for two tabs or near an edge for two visible browsers.
The native title bar moves the whole window. **Return to main** moves one
tab back. Empty split branches and empty floating windows disappear.

## SFTP file transfers

Use **View → New file window** to start locally, even without a profile.
**Connection → SSH tools → Files** starts at the selected SSH login directory.
Each action opens a separate window. Choose a local shortcut or any connected
SSH profile above the tree. Opening a branch loads only its immediate folders.
Double-click a folder, type a path and press Enter, or use **Up** and **Refresh**.
**Icons** and **List** switch the presentation without losing selection.

**Application settings → Local file locations** accepts one absolute path
or shortcut per line. Home and / are the Unix defaults. Windows defaults
to Home, Drives (one entry per drive) and Computer (a drive overview).
These shortcuts set starting points and do not restrict access. Removing a shortcut leaves an open directory in place.

Disconnect closes every tab currently browsing that profile. If SSH drops,
the view is disabled with a red **disconnected** banner. Connect again to
reload the last directory in every affected tab. Transfers are never retried
automatically. Local tabs and unrelated connections remain available.

**Application settings → Maximum parallel transfers** sets the shared limit
(1–16, default 3). **View → File queue** opens the right panel. Select a live
row to cancel its batch. Navigation takes priority over waiting file changes
and can use one extra worker when transfers occupy all ordinary slots.
Lowering the limit lets running work finish.

Select files and folders with Shift or the platform shortcut key. Drag to
a folder in the tree or file area, or to the background of another browser.
Hover over a Files tab to select it. The badge shows **Copy** or **Move** and
the destination. On the same local volume or SSH connection the default is
Move. Other destinations default to Copy. Hold Option to copy or Command to
move on macOS, Ctrl to copy or Shift to move on Windows and Linux. Escape
cancels the drag. Imports from the system file manager are copies.

Drag local selections directly to Finder, Explorer or another app. Its
cursor indicates how it will handle the files. For SFTP, select **Prepare
export**, wait for the download and drag **Drag to other apps** to the
destination. The server originals stay in place. See [external drag and
drop](docs/USER_GUIDE.md#dragging-between-applications) for snapshot lifetime.

**Cut**, **Copy** and **Paste** also work across tabs with the usual keyboard
shortcuts inside the application. **Delete** permanently removes a selection
after confirmation, including nested contents. There is no trash or undo.
Folders merge. For each file conflict compare sizes and modification times,
then choose **Overwrite**, **Skip** or **Cancel batch**. Cancellation leaves
completed changes in place. A skipped or failed move retains its original.
Symbolic links and special files are excluded from recursive operations.

Uncontested local file moves on one volume use a native move. Other
transfers stage each file beside its destination and ask before replacing a
regular file. Select a transfer row and use **Cancel batch** to cancel its batch.
Closing Files cancels its pending directory listing and transfer batches.
An overwrite prompt remains available when the Files pane moves to another
window. The result reports any temporary file that could not be removed. If an
upload's publication is unconfirmed, refresh to check the destination before
retrying. Remote replacement requires the server's atomic rename extension.
A server advertising POSIX rename without hard links can also refuse safe
publication at an unused remote name. See [file recovery](docs/OPERATIONS.md#copy-move-publish-and-recover-files).
On volumes without hard links, such as exFAT, the app copies the completed
staging file into an exclusively opened new file. Local overwrites still
require atomic replacement. Remote-to-remote copies stream through this computer.

## Embedded SSH terminals

Connect a profile, then choose **New terminal** on the Connection tab. Each
terminal opens its own `xterm-256color` PTY on that profile's SSH connection.
Drag its tab out to float it, or use **Full Screen** to give it a dedicated
window. On macOS, each full-screen window uses a native Space. Switch between
them using the macOS Spaces controls. **Exit Full Screen** returns to the
floating window. Drag the tab back or choose **Return to main** to redock it.
Closing a terminal ends its shell. Disconnecting the profile closes its
embedded terminals.

## Keyboard settings

In **Application settings**, select the active local keyboard source. With
**German (Apple)**, finalized macOS Option characters are sent as text in
the focused SSH terminal, RDP and VNC surfaces. Select **Use Option as Meta
in SSH terminals** to send the terminal's Escape prefix instead. This setting
also applies when the shell in an X11 tab has focus.

Choose **German (Windows)** or **US (Windows)** per RDP endpoint. The tab
allows a one-attempt override before sign-in. RDP sends Unicode when
negotiated. **Send target keys** always uses the selected Windows layout's
keys, including Right Alt+Q for @ on German Windows and Shift+2 on US
Windows. Check that the selected layout still matches Windows if someone
changes the layout in the remote session. The tab reports characters that
have no direct key on the chosen layout.

Use **Application settings** to create a named rule set. Record a local chord
and select replacement text or a supported target chord. Select a default
set globally or override it on a desktop endpoint or SSH profile. For
example, Option+L → `@` requests text, while Option+L → Shift+2 requests those
specific target keys. The preview shows both the Unicode and target-key
paths when RDP capabilities are unknown. New sessions use the settings
saved when their tab opens. VNC sends RFB keysyms whose interpretation
depends on the server's keyboard mapping.

## IP-KVM consoles

In the profile editor, open **KVM endpoints** and add a name and a local
HTTP or HTTPS address for each device. In **Connection → Devices**, choose
**Open** beside the device. Sign in through the device's page. Each
open console has its own browser view and sign-in state. The device page
handles keyboard and mouse when the console has focus.

The console can float or enter **Full Screen**. Close its tab to end that
console. If a device is unreachable, restore its connection, close its
tab and open it again.

The macOS ARM64, Windows x64 and Linux x64 app images include the CEFFX
browser, its pinned Chromium runtime, helpers and license notices. The
first console does not download additional browser files. The bundled
CEFFX native build runs the Chromium processes without the Chromium sandbox.
Use these consoles for trusted devices. Linux needs a desktop environment with the CEF system libraries, including GTK, NSS and
X11 libraries. For development runs from a class folder, point the
`sshautoconnect.cef.path` Java system property to the packaged
`cef` directory alongside the application JAR.

## X11 forwarding

In an SSH profile, open **X11** and set **X11 forwarding on Connect** to
**Untrusted (-X)** or **Trusted (-Y)**. Save the profile, reconnect, then
open **New terminal** on the Connection tab. The remote shell receives
the forwarded `DISPLAY` if the server accepts the request. Forwarding on
Connect starts out disabled. Use `-Y` only for applications and accounts
you trust, since it grants wider X11 access.

With forwarding enabled, **Connect** starts and checks the profile's
WeirdX process. WeirdX displays its first window when a remote X11 program
maps it. The profile's normal terminal tabs share that display through a
dedicated SSH login. Commands, SFTP and port forwards still use the
profile's regular SSH login. If WeirdX is unavailable, the application
probes for a usable system X11 server and uses OpenSSH with the selected
`-X` or `-Y` setting. Each system-display terminal runs its own OpenSSH
login using OpenSSH's host-key and authentication settings. If neither
display is available, a normal SSH shell remains available. The status shows
the selected backend or reason for the fallback. **Disconnect** releases
the profile's managed display and its terminal sessions.

The separate **X11 Terminal** action on the Connection tab opens a tab
with its own SSH login, remote PTY and display selection. Its settings are
independent of **X11 forwarding on Connect**. The default **WeirdX, then
system display** prefers WeirdX and probes the system display if WeirdX
cannot start. Previously saved explicit backend choices remain effective.

Choose **Open separate windows on the integrated display (rootless)** on the
profile's **X11** tab to open each managed application window or dialog in its
own native stage. The option applies to both integrated trust policies and to
integrated fallback in **Automatic** mode. Existing profiles open on a shared
virtual screen until the option is selected.
Rootless menus and tooltips open as undecorated popups attached to their
application window. GTK and Qt popup interaction is qualified with the
trusted integrated backend.

In the X11 profile settings, choose the German or US virtual keyboard for the
integrated display. The global keyboard source and the SSH target's rules apply
independently to each new display, including integrated fallback in Automatic
mode. Use the WeirdX helper from the same test release for German Apple text,
the German virtual keyboard or custom rules. The X11 Terminal reports the
active backend. If the installed helper cannot accept the keyboard settings,
the terminal reports that an update is needed and the SSH shell stays available.

For **System display**, the local X server handles keystrokes in its own
windows. In XQuartz on macOS, enable keymap synchronization (`sync_keymap`)
to follow the active macOS layout. The `option_sends_alt` setting selects
whether Option sends Alt or acts as the X11 layout group switch. Review these
settings in XQuartz when typing characters such as `@` with Option.
[XQuartz manual](https://github.com/XQuartz/xorg-server/blob/master/hw/xquartz/man/Xquartz.man)

| Display backend | Behavior |
| --- | --- |
| WeirdX, then system display | Starts and checks a private WeirdX server before opening the terminal. If the helper is unavailable, uses a verified local X11 display with the same trust setting. |
| System display | OpenSSH forwards to the resolved local display. OpenSSH owns authentication and cookies. Untrusted forwarding is the default. The profile can explicitly allow trusted forwarding. |
| Integrated display | A dedicated SSHJ login negotiates X11 forwarding. The first client with a valid setup starts the separately installed WeirdX server. WeirdX presents the tab’s private display as a virtual desktop or as separate windows according to the profile. Closing the last X window leaves the shell and helper available for the next program. Closing the terminal ends the owned login and helper. |
| Integrated display — untrusted forwarding | The same private server starts with a restricted authorization for all forwarded clients. This profile hides SECURITY administration and protects trusted resources, root image data and global input. Individual applications can require operations outside the restricted policy. |
| Automatic | An authenticated `xdpyinfo` check selects a usable system display. A missing discovered display can use WeirdX when the profile allows integrated fallback. The selected trust level determines the integrated policy. Display and authorization failures, missing probe tools and timeouts are reported in the tab. |

### Optional private display server

To use the standalone WeirdX JAR, copy `sshautoconnect-weirdx-standalone.jar`
to `app/lib/` in the Windows app image. On macOS, the equivalent is
`SSHAutoConnect.app/Contents/app/lib/`. On Linux, use `lib/app/lib/` in the
app image. Add it before signing macOS bundles. SSHAutoConnect runs the JAR
as a separate process with its bundled Java and JavaFX base and graphics.
Distribute the matching WeirdX source archive alongside the JAR.

Download the archive for your platform and unpack it as a separate application.
Keep the whole image together. [SSHAutoConnect-WeirdX 2.0.0](https://github.com/kneitzel/WeirdX/releases/tag/v2.0.0)
On macOS, install `SSHAutoConnect-WeirdX.app` in Applications. On any supported platform,
set the `SSHAUTOCONNECT_WEIRDX` environment variable or the
`sshautoconnect.weirdx.launcher` Java system property to the absolute path of
its executable or standalone JAR. An explicit path takes precedence over the
JAR in the app image.
Without either, the app also looks for `SSHAutoConnect-WeirdX` or
`SSHAutoConnect-WeirdX.exe` on `PATH`.

The explicit **Integrated display** modes for the separate **X11 Terminal**
start the private helper on demand when an authorized X11 client connects.
A profile using **X11 forwarding on Connect** prepares its helper during
connection setup. Each forwarded client uses
standard X11 over its own stream on the local Unix-domain socket. The socket
and Xauthority file live in a directory restricted to the local user.
Closing the separate tab or disconnecting the profile releases the
corresponding helper and removes its files.

The system backend requires OpenSSH and local `xauth` for both trust modes.
Use **Local xauth executable** on the profile's **X11** tab to set an absolute
override. The private WeirdX backend handles local authorization itself.
Automatic mode also needs
`xdpyinfo` when it probes an existing display. On macOS those tools can
come from XQuartz. On Windows, use a current Win32 OpenSSH client and a
local X server that listens on loopback TCP and requires Xauthority.
Ensure `xdpyinfo.exe` and `xauth.exe` are on `PATH` or set the profile's
xauth override. The Windows probe checks the profile's local display
override, then `DISPLAY`, then `127.0.0.1:0`. Untrusted forwarding
requires the server's X SECURITY extension.
The remote `sshd` needs `X11Forwarding yes` and working
`xauth` for either backend. The integrated shell stays available with a
status message if the server refuses forwarding.

The integrated login verifies the server against `~/.ssh/known_hosts` and
supports a configured private key, passphrase or password. Use the
application’s regular **Connect** workflow to verify a new fingerprint
before opening an integrated tab. Clients admitted under the same trust
policy can share resources inside their private display. Two remote logins
under the same Unix account can use that account’s shared Xauthority entries,
including entries from trusted sessions. Use separate remote accounts when
applications need separate security domains. The helper listens on a local
Unix-domain socket and opens no TCP port. A helper without usable SECURITY
rejects the untrusted connection.

The integrated tab and system display selection were exercised with Linux
Xvfb and OpenSSH. The earlier macOS system test used OpenSSH 10.5p1 and
XQuartz 2.8.6. Integrated GUI support on Windows is experimental.

## Windows Remote Desktop

Choose **Open** beside the saved RDP endpoint under **Connection → Devices**.
Enter the Windows credentials in the new tab. Direct endpoints work without an
SSH target. For a routed endpoint, connect its SSH target first. The RDP
attempt owns its loopback forward and closes it on cancel, failure or disconnect.

The tab fits the desktop to its available space. Click inside the desktop to
send keyboard and pointer input. Drag the tab out to float it, or use **Full
Screen** to give it a dedicated window. On macOS this uses a native Space.
The same session stays active when exiting full screen or returning the tab to
the main window.

The client uses the classic bitmap desktop and NLA with NTLMv2. The Windows
certificate name comes from the endpoint settings, including when TCP goes
through a loopback listener. A certificate with the wrong name is rejected
before sign-in. If the certificate name matches but its chain is untrusted,
compare the displayed SHA-256 fingerprint with a trusted source before
approving it for that connection. Windows passwords are entered per attempt.
The packaged macOS client was verified against Windows 11 Pro in WinBoat
using NLA over SSH. A direct application profile was checked through a
separate relay to the WinBoat listener.

## VNC over SSH

Connect the profile's SSH target and choose **Open** beside the VNC endpoint
under **Connection → Devices**. Enter the VNC password in the desktop tab.
Each attempt owns its SSH forward. Cancel, disconnect, SSH loss and tab close
release the corresponding listener and clear the desktop.

Click inside the desktop to send input. The image scales to fit and the
pointer follows the scaled image. Drag the tab to float it, or use **Full
Screen** to enter a dedicated native Space on macOS. **Exit Full Screen**
returns to the floating window with the same connection.

The app uses XPipe Vernacular 1.21 from Maven Central. For TigerVNC, use
`VncAuth` on an endpoint reachable through SSH, preferably on the SSH
server's loopback interface. Vernacular prefers `None` if the server advertises
it. This release offers Hextile, RRE, CopyRect and Raw for this viewer, with
desktop-size notifications. VeNCrypt, Tight and ZRLE are unavailable in
Vernacular 1.21. The packaged app was tested with TigerVNC 1.15.0 over SSH.

## Tray and distribution

Application settings include Start in system tray (off by default) and the cleanup
deadline. Window close hides only after successful tray installation. Unavailable
tray or required startup interaction keeps the application accessible. Open/Quit
are available in the tray. The application menu also offers Quit. Native macOS Quit
uses the same unsaved-edit and cleanup path.

Build the self-contained application on the target platform. App-image
generation runs in Maven's normal `package` phase. The packaging scripts run
Maven `install` with the isolated cache.

The **Native builds** GitHub Actions workflow runs tests, starts the packaged
launcher and uploads its archive for macOS ARM64, Linux x64 and Windows x64.
It runs on pull requests targeting `main`, on pushes to `main` and on demand.
Download the ZIP for your platform from the run's **Artifacts** section and
unpack the native archive inside it to preserve the app layout and permissions.
[Native builds on GitHub Actions](https://github.com/kneitzel/SSHAutoConnect/actions/workflows/native-build.yml)

On a manual **Native builds** run, select **Build and test WeirdX on Windows**
to build the standalone JAR, exercise X11 forwarding, and check the packaged
Java runtime and license inventory. This option is off by default. The JAR is
used as a test fixture outside the downloadable application image.

Select **Create a Windows preview with WeirdX and its source** or **Create a
Linux x64 preview with WeirdX and its source** to run the WeirdX checks on the
selected platform and upload a separate preview artifact. It contains the app
archive (`.zip` on Windows or `.tar.gz` on Linux) with the standalone WeirdX JAR,
the matching WeirdX source archive, the third-party license inventory and
`SHA256SUMS`. Both preview options are off by default. Download the files
together for manual testing.

For a GitHub release, merge the approved release version in `pom.xml` and push
an annotated tag for that commit, such as `v1.1.0` for version `1.1.0`. The
**Tagged release** workflow attaches the three native archives, the WeirdX
source archive, the third-party license inventory and SHA-256 checksums. The
Windows archive includes the standalone WeirdX JAR. Run it manually to preview the builds before
pushing the tag. [Tagged release workflow](.github/workflows/release.yml)

```sh
./scripts/package-app
```

On Windows, run from PowerShell in the project directory:

```powershell
.\scripts\package-app.ps1
```

The application contains its own Java runtime and dependencies; end users do not
need to install Java. Maven stages runtime dependencies, the current JAR and the
license in `target/jpackage/input`, then invokes the JDK's jpackage tool directly
through Maven AntRun with `--type app-image`.
This requires no WiX, dpkg-deb, fakeroot or other installer tooling.

For a JAR-only build, explicitly skip app-image creation:

```sh
java scripts/Build.java install -Djpackage.skip=true
```

| Build platform | Launchable application |
| --- | --- |
| macOS | `target/app/SSHAutoConnect.app` |
| Windows | `target/app/SSHAutoConnect/SSHAutoConnect.exe` |
| Linux | `target/app/SSHAutoConnect/bin/SSHAutoConnect` |

Build on the OS where the application will run. On Windows and Linux, distribute
and keep the entire `SSHAutoConnect` directory, including its runtime and libraries.
On macOS, copy the `.app` bundle into Applications or launch it directly.

Native application versions are derived from the Maven version (`1.1-SNAPSHOT`
becomes `1.1.0`); override with `-Dapp.version=1.2.3` when needed. For incremental
builds after a successful verification, `--skip-tests` skips tests while Maven
still compiles/stages the application. The old `--skip-build` flag remains an alias.
On Windows use `-SkipTests` (alias `-SkipBuild`) with the PowerShell wrapper.
Additional Maven options are forwarded by both wrappers.

The image includes [the bilingual license inventory](THIRD-PARTY-LICENSES.md)
and the build-specific inventory and notices under `notices/`. The optional
WeirdX JAR uses the app image's runtime in a separate process. The separately
available WeirdX app image includes its own runtime.

Run `./prototypes/private-x11/verify-ui.sh --package` to rebuild from sources
on Linux and drive the installed launcher against an isolated OpenSSH fixture.
The script tests an xmessage click, xterm typing, xclock resize, independent
profile lifecycles and child-process cleanup. Xvfb supplies the local GTK
desktop in this test. JavaFX needs a graphical desktop on Linux, typically
X11 or Xwayland on a Wayland session. The private X11 forwarding stays on the
SSH connection and the local Unix-domain socket.

Rebuilding refreshes the packaging input and `target/app` output directory,
so repeated builds work without `clean`. To remove artifacts from older packaging
configurations, run `java scripts/Build.java clean install`.
The app retains its explicit macOS bundle identifier `de.kneitzel.SSHAutoConnect`,
platform icons, version metadata and bundled license. Local macOS app images are
not Developer ID signed or notarized.

The shaded executable JAR and Graal native profiles have been retired. Linux
external terminals use the configured executable (default `xterm`); Windows uses
`wt.exe`; macOS uses Terminal.

The ordinary Maven images were built and launched on Apple Silicon macOS,
Debian 13 x86-64, and Windows 11 Pro x86-64. The live SSH, SFTP, X11, RDP and
VNC interoperability run used the macOS image. The Linux and Windows results
cover the packaged launchers and Maven tests. The workspace qualification
report records the test environments and remaining checks.

## License

This project is licensed under the [MIT License](LICENSE.md). Earlier versions
were published under the Unlicense. See the [German and English license
inventory](THIRD-PARTY-LICENSES.md) for all shipped components, including the
separate WeirdX server under GPL-2.0-or-later.
