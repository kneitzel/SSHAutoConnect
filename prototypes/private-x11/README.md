# Private X11 transport qualification

Run `./prototypes/private-x11/verify.sh` from the application checkout with
JDK 25, Docker, Bash, ssh-keygen, openssl, nc and lsof. The script builds the
sibling WeirdX checkout (override with WEIRDX_CHECKOUT), installs its snapshot
into a dedicated Maven cache, and runs an independent test reactor. Source
baseline for the helper is WeirdX commit 5d59b72. No credentials, DISPLAY,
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

This prototype accepts one active X client per helper and implements the Xlib
setup/roundtrip subset only. It has no GUI. The existing packaged X11 Terminal
uses OpenSSH. SSHJ here honors an explicit host, port, user, encrypted key
or keyboard-interactive response, and an independently pinned known_hosts.
OpenSSH config aliases, ProxyJump, agent identities, forwarding and OpenSSH
control sockets are outside this fixture. No fallback to trust-on-first-use or
system keys is enabled by the test.
