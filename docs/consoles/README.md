# Open and close an IP-KVM console

[Connect an RDP or VNC desktop](../desktop/README.md) · [Handbook](../README.md) · [Arrange sessions, read notices and quit](../workspace/README.md)

## Procedure
<!-- doc: id=consoles.use kind=task audience=user,developer -->
<!-- relates: KVM-01 KVM-02 KVM-03 -->

Create a profile with one or more **KVM endpoints**. Enter each device's own HTTP or HTTPS address, including a non-default port if required. Under **Connection → Devices** open the named device and sign in on its page. Only use trusted devices. The bundled Chromium build runs without its Chromium sandbox. Opening a console requires direct device reachability.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| KVM-01 | Save multiple supported console URLs in a profile without SSH. | Reload retains the endpoints and explicit port. Unsupported URLs fail validation. |
| KVM-02 | Add two endpoints and switch to that profile. | Each device offers an Open control while the profile has no SSH connect action. |
| KVM-03 | Open two consoles for a test endpoint. | Each has its own request context and sign-in state. |

## Implementation
<!-- doc: id=consoles.design kind=implementation audience=developer -->
<!-- relates: KVM-01 KVM-02 KVM-03 -->

[KvmEndpoint](../../src/main/java/de/kneitzel/model/KvmEndpoint.java) validates saved URLs. [SSHAutoConnect 638-666](../../src/main/java/de/kneitzel/SSHAutoConnect.java#L638-L666) opens the selected device. [KvmSessionView 137-170](../../src/main/java/de/kneitzel/ui/KvmSessionView.java#L137-L170) creates a client and request context for that console while [CefRuntime 95-187](../../src/main/java/de/kneitzel/ui/CefRuntime.java#L95-L187) owns process-wide startup and the temporary cache. [PackageCef](../../scripts/PackageCef.java) stages the platform-specific runtime. Native helpers and notices belong with the package.

## Operations
<!-- doc: id=consoles.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: KVM-01 KVM-02 KVM-03 -->

If the tab cannot reach the device, verify address and reachability before closing and reopening it. If all devices fail, distinguish native initialization from a device error. Check the complete app image, supported architecture and [platform dependencies](../../README.md#ip-kvm-consoles). Avoid putting credentials into URLs. Wait for coordinated shutdown before examining temporary data.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| KVM-01 | [KvmEndpoint](../../src/main/java/de/kneitzel/model/KvmEndpoint.java) | [RepositoryTest 305-327](../../src/test/java/de/kneitzel/RepositoryTest.java#L305-L327) · Complete |
| KVM-02 | [SSHAutoConnect 838-913](../../src/main/java/de/kneitzel/SSHAutoConnect.java#L838-L913) | [AppLifecycleTest 1268-1305](../../src/test/java/de/kneitzel/AppLifecycleTest.java#L1268-L1305) · Complete |
| KVM-03 | [KvmSessionView 137-170](../../src/main/java/de/kneitzel/ui/KvmSessionView.java#L137-L170) | **Complete** · [PackagedKvmCheck](../../src/test/java/de/kneitzel/PackagedKvmCheck.java) (aeb4b02, macOS 27.2.1 ARM64, isolated copy of app image 1.1.3, bundled CEFFX, loopback HTTP) · A and B started signed out. Reloads kept distinct session markers. Reopening A started signed out and left B intact. Three close callbacks released all three native context handles before Quit. |

[Return to the handbook](../README.md)
