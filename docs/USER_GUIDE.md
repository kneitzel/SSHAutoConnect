# SSHAutoConnect · User guide

[Operations and troubleshooting](OPERATIONS.md) · [Development](DEVELOPMENT.md) · [Specification](SPECIFICATION.md) · [Verification](VERIFICATION.md) · [Overview](README.md)

Follow the workflow or choose a specific task. Use the operations manual for recovery steps.

[SSH Auto Connect user guide](#ssh-auto-connect-user-guide)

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
<!-- doc: id=profiles.use kind=task audience=user,developer -->
<!-- relates: PROFILE-01 PROFILE-02 PROFILE-03 PROFILE-04 PROFILE-05 -->

Use **Profile → New profile**. Choose a recognizable name and enable SSH for terminals, mappings, SFTP or VNC. A direct RDP or IP-KVM profile can omit SSH. Save, reopen the editor and confirm the endpoints. Cancel an unfinished edit before switching profiles. Changes to live settings take effect on a new session.

For a legacy installation check the [platform paths](#authentication-and-storage) first. If only `~/.sshAutoConnect-configs.json` exists, correct invalid entries or explicitly exclude them before **Application → Accept migration**. Verify the proposed command assignments, particularly Stop commands that remain available without new automatic actions.

## Recognize a server and choose credential storage
<!-- doc: id=identity.use kind=task audience=user,developer -->
<!-- relates: IDENTITY-01 IDENTITY-02 IDENTITY-03 IDENTITY-04 -->

Before the first **Connect**, obtain the expected server fingerprint through an independent trusted channel. Confirm only a match. Treat a changed key as a separate investigation. A password authenticates a login while a passphrase opens a private key. Use session-only entry unless encrypted storage is needed.

After moving to another machine, verify the host again and supply credentials in the new session. Check the original workstation and key store before explicitly replacing credentials that cannot be decrypted.

## Connect, inspect mappings and resume setup
<!-- doc: id=connections.use kind=task audience=user,developer -->
<!-- relates: SSH-01 SSH-02 SSH-03 SSH-04 -->

Start with one SSH target. For a service listening on that server's own loopback interface add a mapping with a free local port and the remote service port. For example, a mapping from 18080 to 8080 makes the remote loopback service available at local port 18080 while the mapping is active.

Open **Connection details** after connecting. A partly connected profile can already have working tunnels. Check individual results, fix the cause of the failed step and choose **Retry failed setup** if repeating the outstanding step is appropriate. To apply changed configuration, reconnect.

## Run commands and disconnect deliberately
<!-- doc: id=commands.use kind=task audience=user,developer -->
<!-- relates: COMMAND-01 COMMAND-02 COMMAND-03 COMMAND-04 -->

Give each non-interactive command a name and a timeout. Assign required preparation before starting a mapping only when a failure must prevent forwarding. Choose best effort for optional work. Use **Run** to request a command manually. Read its individual result before retrying an operation with side effects.

Example: a service start succeeds but a required readiness check fails. Confirm the service state independently before **Retry failed setup**. A manual readiness check does not mark the tracked step complete.

## Browse independent local and SFTP locations
<!-- doc: id=navigation.use kind=task audience=user,developer -->
<!-- relates: FILES-01 FILES-02 -->

Use **View → New file window** to begin locally. Use **SSH tools → Files** to begin at the login folder. Keep two windows side by side, navigate one into a folder, and switch between List and Icons. Local shortcuts in **Application settings** control starting points. They do not form an access boundary.

For a busy transfer open **View → File queue**. Folder reads can proceed when ordinary slots are full. Changing **Maximum parallel transfers** applies globally, including local work.

## Copy, move, publish and recover files
<!-- doc: id=transfers.use kind=task audience=user,developer -->
<!-- relates: TRANSFER-01 TRANSFER-02 TRANSFER-03 TRANSFER-04 -->

Use two disposable directories for a first transfer. Select a file or directory, copy it into the second view and check its contents. Repeat with a conflict. **Overwrite**, **Skip** and **Cancel batch** apply as each file is reached. A batch that stops partway may already have copied or moved files. **Delete** permanently removes selected items after confirmation.

For a move, confirm that the intended destination exists before interpreting a missing source. Inspect both sides after interruption. Never repeat an entire interrupted batch blindly.

## Move files across windows and export a snapshot
<!-- doc: id=drag.use kind=task audience=user,developer -->
<!-- relates: DRAG-01 DRAG-02 -->

Check the badge before releasing a drag. A move is normally suggested within the same local volume or SSH connection and a copy between distinct destinations. On macOS use Option for copy and Command for move. On Windows and Linux use Ctrl and Shift respectively. Press Escape before dropping to cancel.

To send an SFTP selection to another application choose **Prepare export**. After preparation drag **Drag to other apps** to a visible receiver. Wait for the receiver to finish and save any edits in a permanent location before quitting. Prepare a new export to pick up server changes.

## Open embedded and external terminals
<!-- doc: id=shell.use kind=task audience=user,developer -->
<!-- relates: SHELL-01 SHELL-02 SHELL-03 -->

Connect a profile and open **New terminal** twice. Start in one shell, switch tabs, then close the first. The second shell has its own working directory and process lifetime. Use **Full Screen** for a dedicated window and **Return to main** to dock again.

For an independent OS client choose **SSH tools → More → External terminal**. Provide credentials through that client. Linux uses the configured terminal executable, Windows uses Windows Terminal and macOS uses Terminal.

## Choose ordinary or independent X11 terminals
<!-- doc: id=forwarding.use kind=task audience=user,developer -->
<!-- relates: X11-01 X11-02 X11-03 X11-04 -->

For forwarding on ordinary shells, enable **X11 forwarding on Connect** in the profile, save and reconnect. Start with untrusted forwarding. Check the X11 status before opening **New terminal**. With the integrated backend, ordinary terminals on that connection share a private display. SFTP, commands and mappings stay on the ordinary login.

For one separate session use **X11 Terminal** and check its own backend. The default first tries WeirdX. **Automatic** has a different order. It probes the system display first. The [backend reference](../README.md#x11-forwarding) lists the controls and prerequisites.

## Operate the WeirdX process
<!-- doc: id=private-display.use kind=task audience=user,developer -->
<!-- relates: DISPLAY-01 DISPLAY-02 DISPLAY-03 -->

Use the [standalone JAR or executable](../README.md#optional-private-display-server). Choose the integrated mode for a private virtual screen. Enable **rootless** for individual application windows. A stage appears when the remote application maps a window. With an explicit integrated backend on a separate tab, the server can start on demand.

Choose a matching server for German Apple input, a German virtual map or keyboard rules. Reopen the display after changing layout settings. Closing only the last X window can leave the shell and display available.

## Separate local input from target layout
<!-- doc: id=keyboard.use kind=task audience=user,developer -->
<!-- relates: KEYS-01 KEYS-02 KEYS-03 -->

Set the actual input source under **Application settings**. For a Windows desktop select the layout installed on the target. For integrated X11 select the virtual map. For a shell decide whether Option should produce text or a Meta prefix. Preview a rule before applying it globally.

For example, Option+L → @ requests text. Option+L → Shift+2 requests specific keys, which can produce another character under a different layout. An endpoint can inherit the global default, select another set or use built-in behavior. Open a new session to pick up a saved change.

## Connect an RDP or VNC desktop
<!-- doc: id=desktop.use kind=task audience=user,developer -->
<!-- relates: DESKTOP-01 DESKTOP-02 DESKTOP-03 DESKTOP-04 -->

Under **Desktop endpoints** choose direct RDP or routing through SSH. For a route connect the SSH target first. Under **Connection → Devices** select **Open**, check the Windows layout and enter credentials for the attempt. Verify the expected certificate identity independently before any trust decision. The endpoint's certificate name can differ from its route.

VNC always needs the SSH target. Open its endpoint, enter the VNC password and connect. Check the server's authentication and encoding choices against the [VNC limitations](../README.md#vnc-over-ssh). Click the desktop to direct keyboard input there.

## Open and close an IP-KVM console
<!-- doc: id=consoles.use kind=task audience=user,developer -->
<!-- relates: KVM-01 KVM-02 KVM-03 -->

Create a profile with one or more **KVM endpoints**. Enter each device's own HTTP or HTTPS address, including a non-default port if required. Under **Connection → Devices** open the named device and sign in on its page. Only use trusted devices. The bundled Chromium build runs without its Chromium sandbox. Opening a console requires direct device reachability.

## Arrange sessions, read notices and quit
<!-- doc: id=workspace.use kind=task audience=user,developer -->
<!-- relates: WORKSPACE-01 WORKSPACE-02 WORKSPACE-03 WORKSPACE-04 -->

Drag a tab header over another group. Use an edge for a split or the centre to join tabs. Escape cancels before release. Use **View → Split Right** or **Split Down** on a group with multiple tabs. Moving a session should preserve its content. A native title bar moves the whole window.

Choose **Help → About SSH Auto Connect** for the version, license and third-party notices. The System tab offers a limited report. Use **Quit** to stop sessions. Closing the main window can hide it when the tray is available. Finish transfers and review drafts before quitting.

## Distinguish launcher, browser and optional display checks
<!-- doc: id=package.use kind=task audience=user,developer -->
<!-- relates: PACKAGE-01 PACKAGE-02 PACKAGE-03 -->

Use the [platform launcher table](../README.md#tray-and-distribution) to choose the executable inside a complete native image. Before relying on it, check the About version and local notices, open a local file window and quit. On a replacement installation preserve the configuration and OS key-store access. Do not copy individual libraries from the previous bundle into a different version.

For a development build use the [project build driver](DEVELOPMENT.md#build-and-run). Distinguish the three checks below. A process surviving startup gives little information about a particular session adapter.

## SSH Auto Connect user guide

SSH Auto Connect keeps several SSH connections running at once. Each profile can
also hold remote desktops and web consoles. You can use the file manager locally
before setting up any connection.

See [the handbook](README.md) for per-task recovery procedures. For a first
incident start with the [checklist](README.md#incident-checklist).

- [Get started](#get-started)
- [Where to find things](#where-to-find-things)
- [Authentication and storage](#authentication-and-storage)
- [Work with connections](#work-with-connections)
- [Arrange tabs and windows](#arrange-tabs-and-windows)
- [Browse and transfer files](#browse-and-transfer-files)
- [Dragging between applications](#dragging-between-applications)
- [Conflicts, progress and interruptions](#conflicts-progress-and-interruptions)
- [Terminals, displays and consoles](#terminals-displays-and-consoles)
- [Keyboard, tray and exit](#keyboard-tray-and-exit)

### Get started

1. Unpack the whole application for your platform. On macOS open
   `SSHAutoConnect.app`, on Windows run `SSHAutoConnect.exe`, and on Linux
   run `bin/SSHAutoConnect`. The app includes Java. Keep its runtime and
   libraries with the launcher.
2. Choose **Profile → New profile**, give it a recognizable name and select
   **Enable SSH target** for SSH, transfers, tunnels or VNC. For a direct RDP or
   IP-KVM profile you can leave SSH disabled.
3. On **Connection**, enter the server name, port (normally 22) and username.
   Enter a private key path for key authentication. A login password authenticates
   to the server. A passphrase unlocks an encrypted private key. Leave unused
   fields empty. Save, select the profile in the sidebar and choose **Connect**.
4. For a first connection, compare the SSH host key fingerprint with a trusted
   record before accepting it. If a previously known key changes, stop and
   verify the change with the administrator. The application refuses a changed key.
5. Check the connection status. Open **Connection details** for individual
   forwarding and command results. Choose **Copy details** to copy them.
   Review the text for private data before sharing it.

### Where to find things

| Control | What it does |
| --- | --- |
| Application → Application settings | Sets tray startup, the cleanup deadline, file locations, concurrent transfers, keyboard source and rules. |
| Application → Accept migration | Writes a reviewed legacy configuration. Appears during migration. |
| Profile menu and sidebar actions | Create, edit or remove profiles. The context menu applies to the clicked profile. |
| View → Connection | Brings back the connection controls after working in another tab. |
| View → New file window | Starts an independent local browser, including when there are no profiles. |
| View → File queue | Shows or hides the application-wide queue on the right. |
| View → Split Right or Split Down | Moves the active tab into an adjacent group when the group can be split. |
| Connection → SSH tools | Opens terminals and file browsers or runs configured commands. |
| Connection → Devices | Opens the selected profile's named desktops or consoles. |
| Help → About SSH Auto Connect | Shows the application version, project link, license, third-party notices and system information. |
| Application → Quit | Handles unsaved changes and shuts down active sessions and helpers. |

On macOS, use the menu bar at the top of the screen. On Windows and Linux,
use the menu bar in the main window. To share the version details, choose
**Help → About SSH Auto Connect → System → Copy system information**.
The copy excludes profiles, connections and file paths.

**Save** applies an edit to future sessions. If offered, reconnect to use the
new settings immediately. **Cancel** discards the draft. Removing a profile
also disconnects its session. Renaming preserves its saved identity.

#### Authentication and storage

Credentials stay in application memory unless you opt into encrypted saving.
The encryption key lives in the OS credential store. If the store is unavailable,
you can use session credentials. Copying the JSON alone to another computer
does not transfer the key. External terminals authenticate independently.

| System | Configuration file |
| --- | --- |
| macOS | `~/Library/Application Support/SSHAutoConnect/config.json` |
| Windows | `%APPDATA%/SSHAutoConnect/config.json` |
| Linux | `$XDG_CONFIG_HOME/SSHAutoConnect/config.json`, normally `~/.config/SSHAutoConnect/config.json` |

If only `~/.sshAutoConnect-configs.json` exists, review each imported item.
Correct or exclude invalid entries and accept the migration. The old file may
contain plaintext passwords and remains untouched. If a damaged or unsupported
configuration opens in recovery mode, preserve a backup, correct the file and
restart. See [migration and credentials](../README.md#configuration-and-first-run).

### Work with connections

**Connect** runs the configured setup. **Connect automatically at startup** attempts it at startup,
without continuous retries. A connection can be partly connected when SSH is
available but setup is incomplete. **Retry failed setup** retries missing
required steps without repeating successful work. A full reconnect reruns setup.
**Disconnect** closes dependent tabs, cancels transfers and runs bounded cleanup.

- In **Forwardings**, add a local and remote port. A browser connecting to
  `127.0.0.1:8080` can reach a service on the SSH server's localhost port
  8080 through a mapping of 8080 to 8080. Choose another local port if busy.
- In **Commands**, name a remote shell command and set its timeout. Select
  **Run command** on the connected profile for a manual invocation. **Cancel
  command** stops waiting locally. A cancelled remote process may still run.
- In **Session events**, assign commands after connect or before disconnect.
  Use **Edit / events** on a mapping for before/after start and stop hooks.
  Order matters. A required preparation failure prevents the guarded step.
  Best-effort failures produce warnings. Keep cleanup commands short.
  The overall cleanup budget defaults to 60 seconds. [Event and retry semantics](../README.md#commands-partial-connections-and-editing)

### Arrange tabs and windows

Drag the **tab header** of a file browser, terminal or device session. The
native window title bar moves the whole window. The same rules apply between
floating windows and inside the main workspace.

| Pointer position at release | Result |
| --- | --- |
| Centre of a group | Add a tab. Drop on its tab strip to choose the insertion point. |
| Left or right content edge | Place the tab beside the destination. |
| Top or bottom content edge | Stack the groups. Aim below the tab strip for the upper half. |
| Outside managed windows | Detach into a floating window where allowed. |

The blue frame shows the resulting area. Grey indicates an unchanged layout.
Escape cancels. Drag a divider to resize. Split again to nest groups. The
tab context menu also offers **Float**, **Return to main** and split actions.
Closing the last tab removes its floating window. The Connection tab stays
in the main window. Moving a session keeps its live content.

### Browse and transfer files

For a first transfer, open **Files** on a connected profile. Choose **New
window** in the file browser to open a local view. Drag one tab to the side
of the other to see both. Use the picker above the tree to change either
browser to another open SSH connection or a local directory.

- **Home** opens the current user's home directory. Unix defaults also include
  `/`. Windows offers a shortcut per drive and **Computer** for the drive overview.
  Under **Application settings → Local file locations**, enter one absolute
  folder per line or use `Home`, `Drives` and `Computer`. The first location is
  the local starting point. Shortcuts do not restrict access.
- Expand a tree arrow to read the next level. Select a folder, double-click
  a folder in the file area or type a path and press Enter. Remote paths use
  slashes. **Up** opens the parent and **Refresh** rereads the current folder.
- **Icons** displays type badges. **List** shows names and, where space permits,
  sizes and modification times. Hover over a shortened name for the full text.
  A file icon identifies its type. Double-clicking a file does not run it.
- Select a range with Shift or individual items with Command on macOS and
  Ctrl elsewhere. Drag to a folder, its tree entry or a browser background.
  Hover over a peer tab to bring it forward. Read the operation badge and
  destination before releasing. Escape cancels the gesture.

| Desired action | macOS | Windows and Linux |
| --- | --- | --- |
| Default | Move on the same local volume or SSH connection, otherwise copy | Same |
| Force a copy | Option | Ctrl |
| Force a move | Command | Shift |

Unknown local volume identity defaults to copy. Different SSH logins count as
separate connections. Dragging in from Finder or Explorer imports a copy.
**Copy**, **Cut**, **Paste** and their usual Command/Ctrl shortcuts operate
inside the application. Paste is disabled until the destination loads. **Delete**
asks for confirmation and permanently removes the selection, including nested
folders. If another file tab was inside a removed folder,
it returns to the nearest surviving parent. There is no recycle bin. A narrow toolbar may put actions in its
overflow menu.

The **More → Upload** and **Download** dialogs remain available for individual
files. Choose the local path and specify the remote file path. The profile's
default upload directory supplies the initial suggestion. In these single-file
dialogs answer **Yes** or **No** to replacement. **Cancel transfer** or
closing the active progress window cancels that transfer.

#### Dragging between applications

- **From this computer** — Drag selected files or folders from either view
  onto a visible Finder or Explorer folder, an editor, a mail draft or another
  target that accepts files. The drag image shows the name or item count.
  The receiving app controls the cursor and can copy, move, open, attach or
  reject the files. A covered file browser cannot receive that drop.
- **From an SSH connection** — For a transfer within SSHAutoConnect, drag
  the rows or icons as usual. For an external app, select **Prepare export**
  below the listing. Wait for the queue to finish, then drag the **Drag to
  other apps** button onto the other app. This offers local copies of the
  entire selection, including nested folders. Originals on the server stay
  in place. Changing the selection cancels an unfinished preparation.
- **Into SSHAutoConnect** — Drop a native file selection on a directory
  or the file area. The queue imports a copy. Use the internal commands
  for a move between SSH connections.

An export needs enough temporary disk space. A prepared copy is a snapshot.
Select the items again and prepare another export to pick up server changes.
Let the receiving app finish reading the files before **Quit**. Save any edits
to a permanent location. SSHAutoConnect removes the temporary copies during
normal shutdown. A crash or interrupted cleanup can leave temporary files
in a directory named `sshautoconnect-export-…` in the system temporary folder.

#### Conflicts, progress and interruptions

The browser merges directories. In the file browser, for an existing regular file compare source
and destination paths, byte counts and modification times. **Overwrite**
replaces that file, **Skip** keeps both versions in place, and **Cancel batch**
stops the remaining selection. Already completed changes remain. Type mismatches,
links and special files are left untouched and reported. File copies transfer
contents. Do not rely on preserving ownership, ACLs, timestamps or executable
bits across a staged copy or move.

**Queue** opens or hides the right panel. It lists active and waiting work
across the application, followed by up to 200 recent results. Select a live
row and choose **Cancel batch** to stop its selection. Hiding the panel lets
work continue. Closing the submitting browser cancels its pending operations.
The default is three parallel operations. **Maximum parallel transfers** accepts
1–16. Folder navigation takes the next available slot and can temporarily use
one additional worker. Lowering the limit allows active jobs to finish.

| Symptom | What to do |
| --- | --- |
| Red **disconnected** banner and grey contents | Reconnect the same profile. Each affected view reloads its directory. If unavailable, retry Refresh or choose another path. Transfers are not replayed. |
| Tab disappears on Disconnect | Expected for a deliberate disconnect. Other profiles and local browsers stay open. |
| Unconfirmed publication | Refresh and compare the actual source and destination before retrying. Do not assume the server rolled back. |
| Server cannot replace safely | Preserve the existing file. Check [safe publication](DEVELOPMENT.md#copy-move-publish-and-recover-files) before retrying. Some servers also refuse new names. |
| Temporary file remains | Check the reported path and confirm the operation has ended before removing any leftover stage. |
| Permission or type error | Check access rights, directory names and conflicting file types. Regular files and ordinary folders are supported. |

### Terminals, displays and consoles

| Task | Controls and behaviour |
| --- | --- |
| Interactive shell | Choose **New terminal** on a connected profile. Every tab owns a shell. Closing it ends the shell. **More → External terminal** opens a separately authenticated OS terminal. |
| Graphical SSH program | Set the **X11** options and reconnect for forwarding in ordinary terminals, or choose **X11 Terminal** for an independent login. Prefer untrusted forwarding. Only grant trusted access to accounts you trust. |
| RDP | Add an endpoint under **Desktop endpoints**, choose direct or SSH routing, host, port and Windows layout. Choose **Open**, enter the account and password, then choose **Connect to Windows**. Verify the certificate if prompted. Credentials are sent only after verification. A tunnel can have a separate certificate name. |
| VNC | Configure a VNC endpoint, connect SSH, choose **Open**, enter its password and choose **Connect to VNC**. The loopback tunnel closes with the session. |
| IP-KVM | Add the device name and HTTP(S) URL under **KVM endpoints**. Choose **Open** and sign in on the device page. Use trusted devices because the embedded Chromium runtime runs without the Chromium sandbox. |
| Full screen | Use **Full Screen** on a supported session, then **Exit Full Screen**. macOS uses native Spaces. Redock the tab to return it to the workspace. |

For setup and limitations see [X11 backends and WeirdX](../README.md#x11-forwarding),
[RDP security](../README.md#windows-remote-desktop), [VNC encodings](../README.md#vnc-over-ssh)
and [IP-KVM runtime](../README.md#ip-kvm-consoles).

### Keyboard, tray and exit

Choose the physical keyboard source in **Application settings**. The Windows
layout belongs to the RDP endpoint. The integrated X11 layout belongs to the
profile. Option can send text or act as Meta in SSH terminals. Record rule sets
to replace a chord with text or a target key, preview the output and choose a
global or session-specific set. Reopen sessions after saving changes.
[Keyboard examples](../README.md#keyboard-settings)

With tray support active, closing the main window hides it. Choose **Open** in
the tray to return or **Quit** to stop the application. If tray setup fails,
the main window stays accessible. Startup in the tray is optional. Before
quitting, let important transfers finish and resolve outstanding edits.
