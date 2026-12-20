# Run commands and disconnect deliberately

[Connect, inspect mappings and resume setup](../connections/README.md) · [Handbook](../README.md) · [Browse independent local and SFTP locations](../navigation/README.md)

## Procedure
<!-- doc: id=commands.use kind=task audience=user,developer -->
<!-- relates: COMMAND-01 COMMAND-02 COMMAND-03 COMMAND-04 -->

Give each non-interactive command a name and a timeout. Assign required preparation before starting a mapping only when a failure must prevent forwarding. Choose best effort for optional work. Use **Run** to request a command manually. Read its individual result before retrying an operation with side effects.

Example: a service start succeeds but a required readiness check fails. Confirm the service state independently before **Retry failed setup**. A manual readiness check does not mark the tracked step complete.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| COMMAND-01 | A best-effort command fails during setup and the user invokes retry. | Connection stays complete and the optional command is not run twice. |
| COMMAND-02 | Edit a command during a partly connected session and run manually. | The session uses its captured command and tracked setup remains incomplete until retry. |
| COMMAND-03 | Let a timed command exceed its deadline on a POSIX fixture. | The result is unconfirmed and a subsequent command still succeeds. |
| COMMAND-04 | Disconnect with slow cleanup and a one-second budget. | The fixture disconnects within its three-second observation window. |

## Implementation
<!-- doc: id=commands.design kind=implementation audience=developer -->
<!-- relates: COMMAND-01 COMMAND-02 COMMAND-03 COMMAND-04 -->

[NamedCommand](../../src/main/java/de/kneitzel/model/NamedCommand.java) supplies the 30-second default. [TargetCoordinator 389-466](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L389-L466) records ordered events and uses the session settings snapshot. [JschTransport 211-260](../../src/main/java/de/kneitzel/runtime/JschTransport.java#L211-L260) executes the remote command. During [TargetCoordinator 471-537](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L471-L537) disconnect cancels transfers, applies the shared cleanup deadline and processes attempted mappings. The default total cleanup budget is 60 seconds.

## Operations
<!-- doc: id=commands.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: COMMAND-01 COMMAND-02 COMMAND-03 COMMAND-04 -->

An unconfirmed result leaves the remote effect unknown. Check the remote application before rerunning a command. Disconnect can complete locally despite cleanup errors. Retain the failed event and its timing, verify any remote services independently and review the budget before the next connection. Avoid logging sensitive command arguments or output.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| COMMAND-01 | [TargetCoordinator 389-433](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L389-L433) | [CoordinatorTest 333-343](../../src/test/java/de/kneitzel/CoordinatorTest.java#L333-L343) · Complete |
| COMMAND-02 | [TargetCoordinator 434-466](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L434-L466) | [CoordinatorTest 400-413](../../src/test/java/de/kneitzel/CoordinatorTest.java#L400-L413) · Complete |
| COMMAND-03 | [JschTransport 211-260](../../src/main/java/de/kneitzel/runtime/JschTransport.java#L211-L260) | [SshIntegrationTest 921-932](../../src/test/java/de/kneitzel/SshIntegrationTest.java#L921-L932) · Complete |
| COMMAND-04 | [TargetCoordinator 471-537](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L471-L537) | [CoordinatorTest 450-461](../../src/test/java/de/kneitzel/CoordinatorTest.java#L450-L461) · Complete |

[Return to the handbook](../README.md)
