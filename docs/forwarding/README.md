# Choose ordinary or independent X11 terminals

[Open embedded and external terminals](../shell/README.md) · [Handbook](../README.md) · [Operate the WeirdX process](../private-display/README.md)

## Procedure
<!-- doc: id=forwarding.use kind=task audience=user,developer -->
<!-- relates: X11-01 X11-02 X11-03 X11-04 -->

For forwarding on ordinary shells, enable **X11 forwarding on Connect** in the profile, save and reconnect. Start with untrusted forwarding. Check the X11 status before opening **New terminal**. With the integrated backend, ordinary terminals on that connection share a private display. SFTP, commands and mappings stay on the ordinary login.

For one separate session use **X11 Terminal** and check its own backend. The default first tries WeirdX. **Automatic** has a different order. It probes the system display first. The [backend reference](../../README.md#x11-forwarding) lists the controls and prerequisites.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| X11-01 | No profile display backend is available when forwarding is requested. | A diagnostic remains visible and the fallback shell is usable. |
| X11-02 | Probe an absent display in Automatic mode and then an authorization failure. | Only confirmed absence permits opted-in private fallback. The selected trust is retained and errors propagate. |
| X11-03 | Request forwarding on two normal terminals using the same prepared private backend. | The fixture observes the same forwarded authorization and the second shell still responds after the first closes. |
| X11-04 | Resolve the Windows local display from override, environment or fallback. | An override takes priority and the fixture rejects a nonlocal address. |

## Implementation
<!-- doc: id=forwarding.design kind=implementation audience=developer -->
<!-- relates: X11-01 X11-02 X11-03 X11-04 -->

[ProfileX11 103-187](../../src/main/java/de/kneitzel/runtime/ProfileX11.java#L103-L187) selects the profile-owned route. [ProfileX11 225-247](../../src/main/java/de/kneitzel/runtime/ProfileX11.java#L225-L247) falls back to a plain shell when opening a forwarded shell fails. [X11Opening](../../src/main/java/de/kneitzel/ui/X11Opening.java) coordinates an independent tab. [X11DisplayChoice 26-34](../../src/main/java/de/kneitzel/runtime/X11DisplayChoice.java#L26-L34) distinguishes a missing display from an error in the probe. [X11Terminal](../../src/main/java/de/kneitzel/runtime/X11Terminal.java) and [WindowsX11](../../src/main/java/de/kneitzel/runtime/WindowsX11.java) configure system forwarding. [PrivateX11Shell](../../src/main/java/de/kneitzel/runtime/PrivateX11Shell.java) provides the SSHJ login for private forwarding.

## Operations
<!-- doc: id=forwarding.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: X11-01 X11-02 X11-03 X11-04 -->

For a missing remote DISPLAY check the selected mode and trust setting, remote forwarding policy and remote xauth installation. The system path additionally depends on local OpenSSH and authorization tools. Verify an existing local display before choosing it. Separate remote logins sharing one account may also share access to its authority records. Use the private-display chapter for launcher diagnosis.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| X11-01 | [ProfileX11 103-137](../../src/main/java/de/kneitzel/runtime/ProfileX11.java#L103-L137) | [ProfileX11Test 127-137](../../src/test/java/de/kneitzel/runtime/ProfileX11Test.java#L127-L137) · Complete |
| X11-02 | [X11DisplayChoice 26-34](../../src/main/java/de/kneitzel/runtime/X11DisplayChoice.java#L26-L34) | [X11DisplayChoiceTest 26-61](../../src/test/java/de/kneitzel/runtime/X11DisplayChoiceTest.java#L26-L61) · Complete |
| X11-03 | [ProfileX11 140-187](../../src/main/java/de/kneitzel/runtime/ProfileX11.java#L140-L187) | [SshIntegrationTest 146-191](../../src/test/java/de/kneitzel/SshIntegrationTest.java#L146-L191) · Complete |
| X11-04 | [WindowsX11](../../src/main/java/de/kneitzel/runtime/WindowsX11.java) | [WindowsX11Test 30-36](../../src/test/java/de/kneitzel/runtime/WindowsX11Test.java#L30-L36) · Complete |

[Return to the handbook](../README.md)
