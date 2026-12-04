# Changes

## Unreleased

### Fixed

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
