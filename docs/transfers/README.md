# Copy, move, publish and recover files

[Browse independent local and SFTP locations](../navigation/README.md) · [Handbook](../README.md) · [Move files across windows and export a snapshot](../drag/README.md)

## Procedure
<!-- doc: id=transfers.use kind=task audience=user,developer -->
<!-- relates: TRANSFER-01 TRANSFER-02 TRANSFER-03 TRANSFER-04 -->

Use two disposable directories for a first transfer. Select a file or directory, copy it into the second view and check its contents. Repeat with a conflict. **Overwrite**, **Skip** and **Cancel batch** apply as each file is reached. A batch that stops partway may already have copied or moved files. **Delete** permanently removes selected items after confirmation.

For a move, confirm that the intended destination exists before interpreting a missing source. Inspect both sides after interruption. Never repeat an entire interrupted batch blindly.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| TRANSFER-01 | Move several colliding files and choose overwrite, skip and cancellation in order. | The completed move persists. The skipped and cancelled sources and existing destinations survive. |
| TRANSFER-02 | Attempt to copy a tree into its own child. | The operation fails without recurring into a new nested tree. |
| TRANSFER-03 | Create a new local file from staging while another file already occupies the destination. | Exclusive publication refuses replacement and preserves the existing content. |
| TRANSFER-04 | Compare a rejected remote replacement with a lost publication acknowledgement. | The first leaves the original file. The second reports unconfirmed even though the fixture has the replacement. |

## Implementation
<!-- doc: id=transfers.design kind=implementation audience=developer -->
<!-- relates: TRANSFER-01 TRANSFER-02 TRANSFER-03 TRANSFER-04 -->

[FileOperations 187-274](../../src/main/java/de/kneitzel/runtime/FileOperations.java#L187-L274) expands directory work incrementally. [FileAccess](../../src/main/java/de/kneitzel/runtime/FileAccess.java) streams between endpoints. A remote-to-remote copy passes through this computer. [SftpFiles 225-271](../../src/main/java/de/kneitzel/runtime/SftpFiles.java#L225-L271) checks for safe remote publication. Replacement requires POSIX rename. A server with replacement semantics but no hard-link extension can also refuse creation at an unused remote name to avoid clobbering a concurrent file. [SftpFiles 331-397](../../src/main/java/de/kneitzel/runtime/SftpFiles.java#L331-L397) handles local publication, including exclusive-create fallback.

The single-file dialogs share the queue through [TargetCoordinator 611-656](../../src/main/java/de/kneitzel/runtime/TargetCoordinator.java#L611-L656). Each item reports an outcome. A lost acknowledgement after a rename can leave the destination changed even if the transfer reports uncertainty.

## Operations
<!-- doc: id=transfers.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: TRANSFER-01 TRANSFER-02 TRANSFER-03 TRANSFER-04 -->

For **Unconfirmed**, refresh both listings and compare the destination with the expected content. Preserve the source until the result is known. A rejected overwrite and an unconfirmed publication require different recovery. For a reported staging path, confirm the operation has stopped before inspecting any leftovers. Review [the file guide](../user-guide.md#conflicts-progress-and-interruptions) for type conflicts and unsupported links.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| TRANSFER-01 | [FileOperations 187-274](../../src/main/java/de/kneitzel/runtime/FileOperations.java#L187-L274) | [FileOperationsTest 38-60](../../src/test/java/de/kneitzel/runtime/FileOperationsTest.java#L38-L60) · Complete |
| TRANSFER-02 | [FileOperations 93-142](../../src/main/java/de/kneitzel/runtime/FileOperations.java#L93-L142) | [FileOperationsTest 67-75](../../src/test/java/de/kneitzel/runtime/FileOperationsTest.java#L67-L75) · Complete |
| TRANSFER-03 | [SftpFiles 369-415](../../src/main/java/de/kneitzel/runtime/SftpFiles.java#L369-L415) | [SftpFilesTest 26-35](../../src/test/java/de/kneitzel/runtime/SftpFilesTest.java#L26-L35) · Complete |
| TRANSFER-04 | [SftpFiles 225-271](../../src/main/java/de/kneitzel/runtime/SftpFiles.java#L225-L271) | [SshIntegrationTest 784-819](../../src/test/java/de/kneitzel/SshIntegrationTest.java#L784-L819) · Complete |

[Return to the handbook](../README.md)
