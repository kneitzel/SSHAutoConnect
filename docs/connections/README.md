# Connect, inspect mappings and resume setup

[Recognize a server and choose credential storage](../identity/README.md) · [Handbook](../README.md) · [Run commands and disconnect deliberately](../commands/README.md)

## Procedure
<!-- doc: id=connections.use kind=task audience=user,developer -->
<!-- relates: SSH-01 SSH-02 SSH-03 SSH-04 -->

Start with one SSH target. For a service listening on that server's own loopback interface add a mapping with a free local port and the remote service port. For example, a mapping from 18080 to 8080 makes the remote loopback service available at local port 18080 while the mapping is active.

Open **Connection details** after connecting. A partly connected profile can already have working tunnels. Check individual results, fix the cause of the failed step and choose **Retry failed setup** if repeating the outstanding step is appropriate. To apply changed configuration, reconnect.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| SSH-01 | Start a configured mapping against the fixture and exchange bytes. | The local client receives the forwarded payload. |
| SSH-02 | A required session preparation fails before mapping setup. | Mapping creation is skipped. A successful retry reaches connected state. |
| SSH-03 | Only the second of two mappings fails on first setup. Retry it. | Both finish active. The first is installed once and successful preparation is not repeated. |
| SSH-04 | A required command fails after a tunnel starts. Retry setup. | The partly connected session retains its tunnel and proceeds with incomplete commands. |

## Implementation
<!-- doc: id=connections.design kind=implementation audience=developer -->
<!-- relates: SSH-01 SSH-02 SSH-03 SSH-04 -->

[TargetCoordinator 296-375](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L296-L375) captures the live setup state, tracks attempted and active mappings and resumes incomplete work. [JschTransport 175-190](../../src/main/java/de/kneitzel/runtime/JschTransport.java#L175-L190) binds configured mappings on local loopback and routes to localhost at the remote end. A desktop route uses a dynamically assigned port and has a different lifetime. [TargetCoordinator 734-763](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L734-L763) computes status separately from transport reachability.

## Operations
<!-- doc: id=connections.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: SSH-01 SSH-02 SSH-03 SSH-04 -->

If a port bind fails, check whether another profile or process already occupies that local port. An accepted local connection alone does not establish that the remote service works. Check a harmless application-level response. After transport loss inspect the remote service before reconnecting. Startup auto-connect does not continuously recover dropped sessions.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| SSH-01 | [JschTransport 175-181](../../src/main/java/de/kneitzel/runtime/JschTransport.java#L175-L181) | [SshIntegrationTest 292-319](../../src/test/java/de/kneitzel/SshIntegrationTest.java#L292-L319) · Complete |
| SSH-02 | [TargetCoordinator 345-358](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L345-L358) | [CoordinatorTest 284-296](../../src/test/java/de/kneitzel/CoordinatorTest.java#L284-L296) · Complete |
| SSH-03 | [TargetCoordinator 332-375](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L332-L375) | [CoordinatorTest 259-274](../../src/test/java/de/kneitzel/CoordinatorTest.java#L259-L274) · Complete |
| SSH-04 | [TargetCoordinator 345-375](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L345-L375) | [CoordinatorTest 306-323](../../src/test/java/de/kneitzel/CoordinatorTest.java#L306-L323) · Complete |

[Return to the handbook](../README.md)
