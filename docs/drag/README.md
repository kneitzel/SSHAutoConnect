# Move files across windows and export a snapshot

[Copy, move, publish and recover files](../transfers/README.md) · [Handbook](../README.md) · [Open embedded and external terminals](../shell/README.md)

## Procedure
<!-- doc: id=drag.use kind=task audience=user,developer -->
<!-- relates: DRAG-01 DRAG-02 -->

Check the badge before releasing a drag. A move is normally suggested within the same local volume or SSH connection and a copy between distinct destinations. On macOS use Option for copy and Command for move. On Windows and Linux use Ctrl and Shift respectively. Press Escape before dropping to cancel.

To send an SFTP selection to another application choose **Prepare export**. After preparation drag **Drag to other apps** to a visible receiver. Wait for the receiver to finish and save any edits in a permanent location before quitting. Prepare a new export to pick up server changes.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| DRAG-01 | Compare same-location and cross-location drag defaults and apply an explicit modifier. | The modifier selects the requested action, with copy winning if both modifiers are set. |
| DRAG-02 | Complete preparation, offer the snapshot and close the original tab. | An external reader can continue reading its copy until coordinated application shutdown. |

## Implementation
<!-- doc: id=drag.design kind=implementation audience=developer -->
<!-- relates: DRAG-01 DRAG-02 -->

[FileDrag 141-224](../../src/main/java/de/kneitzel/ui/FileDrag.java#L141-L224) negotiates a drop with the destination. [DragModifiers](../../src/main/java/de/kneitzel/ui/DragModifiers.java) translates platform choices. The JavaFX dragboard fixture [NativeDrop 25-58](../../src/test/java/de/kneitzel/ui/NativeDrop.java#L25-L58) checks negotiated modes and visual hints. A foreign file list enters as a copy. A drag of a local file into another application is subject to that application's behavior.

[ExportButton 42-83](../../src/main/java/de/kneitzel/ui/ExportButton.java#L42-L83) creates a cancellable request. [FileExport 25-45](../../src/main/java/de/kneitzel/runtime/FileExport.java#L25-L45) prepares a snapshot through the existing queue. [FileActions 123-154](../../src/main/java/de/kneitzel/ui/FileActions.java#L123-L154) retains offered copies for external readers and arranges disposal. The snapshot contains local data. Remote originals remain in place.

## Operations
<!-- doc: id=drag.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: DRAG-01 DRAG-02 -->

If preparation fails inspect free space and the file queue. Changing selection discards a pending, unoffered request. On an interrupted shutdown, inspect only the affected session's `sshautoconnect-export-…` directory after verifying all readers are finished. A prepared copy is temporary. [Snapshot details](../user-guide.md#dragging-between-applications)

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| DRAG-01 | [DragModifiers](../../src/main/java/de/kneitzel/ui/DragModifiers.java) | [FileDragTest 13-19](../../src/test/java/de/kneitzel/ui/FileDragTest.java#L13-L19) · Complete |
| DRAG-02 | [FileActions 123-154](../../src/main/java/de/kneitzel/ui/FileActions.java#L123-L154) | **Partial** · [delayedNativeExport](../../src/test/java/de/kneitzel/SshIntegrationTest.java) (aeb4b02, Linux ARM64, Temurin 25, JavaFX 27.0.1.1, Xvfb and Openbox, loopback SFTP) · A separate AWT process accepted the SFTP drag, waited for FilesView.close, then read all eight bytes. The remote original matched. FileActions.shutdown removed the snapshot. Repeat through normal application Quit on the supported desktops. |

[Return to the handbook](../README.md)
