# SSH Auto Connect user guide

SSH Auto Connect keeps several SSH connections running at once. Each profile can
also hold remote desktops and web consoles. You can use the file manager locally
before setting up any connection.

See [the handbook](README.md) for per-task recovery procedures. For a first
incident start with the [checklist](README.md#incident-checklist).

## Get started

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

## Where to find things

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

### Authentication and storage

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

## Work with connections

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

## Arrange tabs and windows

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

## Browse and transfer files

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

### Dragging between applications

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

### Conflicts, progress and interruptions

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
| Server cannot replace safely | Preserve the existing file. Check [safe publication](transfers/README.md#implementation) before retrying. Some servers also refuse new names. |
| Temporary file remains | Check the reported path and confirm the operation has ended before removing any leftover stage. |
| Permission or type error | Check access rights, directory names and conflicting file types. Regular files and ordinary folders are supported. |

## Terminals, displays and consoles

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

## Keyboard, tray and exit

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
