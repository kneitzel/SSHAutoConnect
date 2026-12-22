# Changes

## 1.1.3-SNAPSHOT

- Use the system menu bar on macOS and the main window menu on Windows and Linux.
- Open **Help → About SSH Auto Connect** for the version, offline notices and a copyable system summary.

## 1.1.2

- Open multiple local and SSH file windows with configurable locations, lazy trees, type icons and list or icon views.
- Copy, move and delete folders recursively with per-file decisions and a shared priority queue.
- Use native file drags with a system cursor and destination feedback. Drag local selections directly to other apps or prepare a temporary SFTP export.
- Split the workspace from the View menu or drag a tab between main and floating groups.
- Recover file views after connection loss and close dependent tabs on deliberate disconnect.
- Added English [user](docs/USER_GUIDE.md#ssh-auto-connect-user-guide) and [developer](docs/DEVELOPMENT.md#ssh-auto-connect-developer-guide) guides.

## 1.1.1

### Connection view

- Present SSH sessions and device connections in a dedicated view. Profile
  actions are available from the sidebar and its context menu.
- Include the standalone WeirdX helper with its blue X icon in the Windows
  release. The matching source archive and license inventory are available as
  release downloads.

### Fixed

- Prevent a native macOS crash during KVM browser startup by disabling Chromium
  segmentation and its metrics engine.
- Report X11 forwarding setup failures in the SSH terminal and identify where
  to check `xauth`.
- Fixed intermittent timeouts in the Linux package test after closing the first
  of two X11 terminal tabs. The test waits for the previous X11 client to exit,
  focuses the surviving tab, and checks that its SSH shell answers before
  sending follow-up commands.
- Fixed a race in the desktop-forwarding integration test. The loopback port
  check now allows a bounded wait for the listener to close after lease release
  or SSH disconnect.

### X11 forwarding

- The bundled WeirdX helper starts on demand for each integrated X11 terminal
  tab. The Rootless option opens application windows and dialogs as separate
  JavaFX windows. GTK and Qt menus and tooltips were verified with trusted
  forwarding at 1× and 2×.

### Verification

The full Linux package test passed with 60 app tests passed and 5 skipped.
After the first tab closed, the second retained its original SSH shell,
WeirdX process, and display ID. A fresh Xlib probe connected, a new `xmessage`
returned `Accept` with exit code 37 after a native click, and `id -un` returned
`bob` in the same terminal afterwards.

[Packaged launcher qualification](prototypes/private-x11/README.md#packaged-launcher)

The final macOS arm64 app image also passed 60 app tests with 5 skipped.
Over SSH, Rootless main and dialog windows received native mouse and key
events, resized in both directions, and closed independently. The untrusted
OpenSSH system path through XQuartz 2.8.6 passed native `xmessage` clicks and
keyboard input in `xterm`.

The final Windows 11 x64 app image passed 59 app tests with 6 skipped.
With no external X server, automatic mode started the bundled WeirdX helper
on demand. A remote Xlib client received focus, mouse, keyboard, resize, and
close events for its separate Rootless main and dialog windows. `xmessage`
returned `Accept` with exit code 37, `xterm` received `win42` followed by
Enter, and `xclock` rendered and exited after its native window closed.
Closing the X11 tab stopped the helper while the app remained open.
