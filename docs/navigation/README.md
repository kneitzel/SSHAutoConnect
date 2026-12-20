# Browse independent local and SFTP locations

[Run commands and disconnect deliberately](../commands/README.md) · [Handbook](../README.md) · [Copy, move, publish and recover files](../transfers/README.md)

## Procedure
<!-- doc: id=navigation.use kind=task audience=user,developer -->
<!-- relates: FILES-01 FILES-02 -->

Use **View → New file window** to begin locally. Use **SSH tools → Files** to begin at the login folder. Keep two windows side by side, navigate one into a folder, and switch between List and Icons. Local shortcuts in **Application settings** control starting points. They do not form an access boundary.

For a busy transfer open **View → File queue**. Folder reads can proceed when ordinary slots are full. Changing **Maximum parallel transfers** applies globally, including local work.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| FILES-01 | Wait with a file change queued behind active work and submit folder reads. | Navigation completes before the waiting change, which can run afterwards. |
| FILES-02 | Lose the SSH session, reconnect, refresh, then deliberately disconnect. | Remote browsers recover after reconnect and the local browser remains after disconnect. |

## Implementation
<!-- doc: id=navigation.design kind=implementation audience=developer -->
<!-- relates: FILES-01 FILES-02 -->

[FilesView 207-266](../../src/main/java/de/kneitzel/ui/FilesView.java#L207-L266) reconciles live sessions by stable target identity. [FilesView 308-369](../../src/main/java/de/kneitzel/ui/FilesView.java#L308-L369) coordinates navigation. [DirectoryListing](../../src/main/java/de/kneitzel/runtime/DirectoryListing.java) handles queued local reads. [FileQueue 40-45](../../src/main/java/de/kneitzel/runtime/FileQueue.java#L40-L45) accepts 1–16 concurrent changes with a default of three from [AppConfig 20-30](../../src/main/java/de/kneitzel/model/AppConfig.java#L20-L30). Navigation can use a separate temporary admission when ordinary workers are busy.

## Operations
<!-- doc: id=navigation.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: FILES-01 FILES-02 -->

An unexpected drop leaves the affected listing disabled. Reconnect that target and check the reloaded directory. Refresh or change to a surviving parent if it has moved. Explicit disconnect closes the target's active remote browsers. A local view should survive. Check affected files individually because reloading a listing does not resume a transfer.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| FILES-01 | [FileQueue 127-163](../../src/main/java/de/kneitzel/runtime/FileQueue.java#L127-L163) | [FileQueueTest 44-75](../../src/test/java/de/kneitzel/runtime/FileQueueTest.java#L44-L75) · Complete |
| FILES-02 | [FilesView 207-266](../../src/main/java/de/kneitzel/ui/FilesView.java#L207-L266) | [AppLifecycleTest 943-1039](../../src/test/java/de/kneitzel/AppLifecycleTest.java#L943-L1039) · Complete |

[Return to the handbook](../README.md)
