# Private X11 transport qualification

Run `./prototypes/private-x11/verify.sh` from the application checkout with
JDK 25, Docker, Bash, ssh-keygen, openssl, nc and lsof. The script builds the
sibling WeirdX checkout (override with WEIRDX_CHECKOUT), packages the helper image, installs its snapshot
into a dedicated Maven cache, and runs an independent test reactor. The prototype
uses the WeirdX `2.0.0-SNAPSHOT` helper. No credentials, DISPLAY,
sshd, xauth, X server or X11 libraries from the workstation are needed for
the login or Xlib checks. The disposable container binds SSH to a dynamic
loopback port, generates a host key and configures three key-based test
accounts and a keyboard-interactive account.

The test opens real SSHJ sessions with PTYs and X11 forwarding on one
sshd. Two Xlib clients remain open concurrently. Each reads its helper's
unique server vendor and performs GetInputFocus. The explicit test-cookie path
supplies only a synthetic authorization from the test fixture. It never writes
the cookie value to test output. The host checks both helpers with lsof, exercises
PTY resize, closes one transport, opens a new one and checks revocation.

Each transport has a separate listener, remote proxy cookie, private cookie,
helper PID and display identity. This protects the local X11 port boundary.
**Remote Unix identity matters.** Stock sshd and xauth install both cookies
in one authority file for two logins under one UID. The tests expect a
normal client of that UID to reach either display using its matching
authority, while presenting A's cookie to B is rejected. Two separate Unix
accounts on the same host have separate authority files and cannot open each
other's display in this fixture. Treat a shared remote account as a single
trust domain. Strong separation between mutually untrusted sessions requires
server-side isolation that also protects the credentials.

The helper accepts up to eight channels on one display. The harness compiles the production adapter from the application sources. The harness resolves the fixed launcher
inside the freshly built application image. The packaged X11 Terminal uses this same adapter and starts its helper on demand.

The slow-reader check uses three persistent real X clients on two PTYs'
forwarded displays. One client issues GetInputFocus with XCB and defers reading
its reply. A test gate at the SSH output stream also holds that specific write,
so a successful peer roundtrip proves progress even with real socket buffering.
A second client reads the producer's pixmap pixel, focus, selection and root
property. A third checks the independent display. Both observers stay connected
while the producer exits without XCloseDisplay. The tests also exercise the
pending-setup and channel limits, startup EOF and helper termination.

The existing packaged X11 Terminal
uses OpenSSH. SSHJ here honors an explicit host, port, user, encrypted key
or keyboard-interactive response, and an independently pinned known_hosts.
OpenSSH config aliases, ProxyJump, agent identities, forwarding and OpenSSH
control sockets are outside this fixture. No fallback to trust-on-first-use or
system keys is enabled by the test.

## JavaFX and SSH qualification

Run `./prototypes/private-x11/verify-ui.sh` with Docker, Bash, ssh-keygen
and openssl. A second disposable Linux container runs the packaged helper
and a private Xvfb desktop. Its native test driver operates only on that
desktop. The two containers share loopback for SSH. The script publishes
no host ports. Maven runs inside the desktop container.

The `--package` and `--tabs` modes build SSHAutoConnect using the Gitea snapshots
in the application POM. The helper qualification modes use the sibling WeirdX
checkout or `WEIRDX_CHECKOUT` to exercise local source changes.

At 1× the script runs all transport and UI cases. At 2× it repeats the four
UI cases. A rendered xmessage button must contain text pixels before the
native click. The test checks both its printed label and its distinct exit
status. Other cases type into xterm, inspect xclock pixels after resize,
and check native coordinates, modifiers, focus-loss releases, window close,
and virtual pointer warp against a remote Xlib observer. Screenshots of
the test stage and JUnit reports land under `target/ui-qualification/`.

## Desktop conventions and SECURITY

Run `./prototypes/private-x11/verify-ui.sh --extensions` to build the expanded
fixture with `twm`, `xclip`, `zenity` and `qterminal`. It checks actual
selection transfers, ICCCM window state and close delivery, and the GTK/X11
and Qt/XCB workflows over SSH. Screenshots and the JUnit report are written
under `target/ui-qualification/`. For a focused reproduction, set
`X11_EXTENSION_TESTS` to a Surefire selector such as
`IsolationTest#privateSecurity+restrictedBootstrap`.

Run `./prototypes/private-x11/verify-ui.sh --rootless` to qualify independent
native stages using a two-window Xlib application and a GTK 3 modal dialog over
SSH. The Xlib case exercises trusted and untrusted forwarding, focus and
stage-local input, resize in both directions, painting beyond the virtual
root, and independent close. Both cases run on the isolated Linux desktop at
1× and 2× and save screenshots and JUnit reports under
`target/ui-qualification/`.

The same runner tests real GTK 3 and Qt 5 menus and tooltips on their X11
backends over trusted SSH forwarding. The tests move the native owner and
check visible popup pixels at the expected relative position. They activate
a menu item, dismiss menus with Escape and an outside click, and verify
tooltip appearance on hover and dismissal on pointer exit. Use
`X11_ROOTLESS_TESTS=IsolationTest#rootlessPopups` to repeat these cases alone.

The private SECURITY cases check separate trusted and untrusted connections
on the same helper and the production adapter's untrusted bootstrap. They
exercise authorization expiry and live revocation, extension discovery, and
access rules using real Xlib clients. The same run uses OpenSSH `-X` and
`-Y` with an authenticated Xvfb reference, and confirms that OpenSSH
withholds forwarding when SECURITY is disabled.


Run `./prototypes/private-x11/verify-ui.sh --tabs` to build the full
application image and test the production Dockables on the private Xvfb
desktop. The two tabs log into the same OpenSSH host. Before the first X
requests there are no helper children. Two simultaneous X clients on each
tab share a display vendor ID, and the two tabs have distinct IDs and PIDs.
Closing one tab reaps its child. A fresh request in the remaining tab uses
the original display. The qualification also checks the system display
with real Xauthority and the existing OpenSSH backend.


## Packaged launcher

Run `./prototypes/private-x11/verify-ui.sh --package` to qualify the normal
`app-image` on Linux. It copies clean build inputs into a disposable container,
resolves the WeirdX pin from Git and runs the normal Maven verification and
packaging path. The native app launcher starts with OpenSSH and xauth absent
from its command path. Xvfb supplies only the local GTK desktop.

The driver presses the real Connection and X11 Terminal controls. It checks
the child's executable path in the image, the xmessage button label and exit
status, xterm's received text, and xclock's pixels before and after a resize.
After opening a second profile, it records resident memory and verifies both
helpers have no listening TCP socket. Closing the first tab reaps its child.
The driver waits for the selected terminal to acknowledge input by reporting
its remote shell PID. After closing the first tab, the second keeps that PID
and its original WeirdX process and display ID. The driver starts a fresh
Xlib display probe and a new xmessage in the remaining tab, clicks Accept in
the native window, and checks that the shell still executes `id -un` afterwards.
The second profile uses the restricted integrated backend and checks root
image access and SECURITY discovery through the launched application. It also
starts the Xlib main window and dialog in rootless mode and closes them
independently through their native stages.
Screenshots and measurements are written to `target/package-qualification/`.
On a UI failure the driver also captures the main window when it is available.
