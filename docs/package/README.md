# Distinguish launcher, browser and optional display checks

[Arrange sessions, read notices and quit](../workspace/README.md) · [Handbook](../README.md)

## Procedure
<!-- doc: id=package.use kind=task audience=user,developer -->
<!-- relates: PACKAGE-01 PACKAGE-02 PACKAGE-03 -->

Use the [platform launcher table](../../README.md#tray-and-distribution) to choose the executable inside a complete native image. Before relying on it, check the About version and local notices, open a local file window and quit. On a replacement installation preserve the configuration and OS key-store access. Do not copy individual libraries from the previous bundle into a different version.

For a development build use the [project build driver](../developer-guide.md#build-and-run). Distinguish the three checks below. A process surviving startup gives little information about a particular session adapter.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| PACKAGE-01 | Run a newly packaged application through the launcher smoke check with an isolated home. | The process stays alive for the ten-second observation window. |
| PACKAGE-02 | Run the packaged browser fixture with two synthetic consoles. | Both confirm decoded frames and helper processes terminate after shutdown. |
| PACKAGE-03 | Configure a test image with a standalone WeirdX JAR in the application library directory. | Discovery selects the JAR beside the application and the fixture starts a separate JVM. |

## Implementation
<!-- doc: id=package.design kind=implementation audience=developer -->
<!-- relates: PACKAGE-01 PACKAGE-02 PACKAGE-03 -->

[Build 30-78](../../scripts/Build.java#L30-L78) selects the isolated Maven cache. The normal [package configuration](../../pom.xml) produces the host's runtime and launcher. [PackageCef 80-124](../../scripts/PackageCef.java#L80-L124) checks the browser dependency and records runtime provenance. The [native workflow](../../.github/workflows/native-build.yml) exercises the launcher and browser. The [WebRTC fixture](../../.github/scripts/kvm-smoke.html) supplies synthetic browser traffic. The optional [WeirdX launch](../private-display/README.md) uses a separate Java process.

## Operations
<!-- doc: id=package.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: PACKAGE-01 PACKAGE-02 PACKAGE-03 -->

For early exit check the launcher log, platform architecture, native libraries and complete bundle layout. For a surviving application with browser failures check the CEF helper and runtime files. For an isolated display failure check whether the selected package includes WeirdX, then the explicit launcher path. A separate display failure need not prevent ordinary SSH. Verify an approved replacement bundle on its target platform before removing the old one.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| PACKAGE-01 | [Launcher](../../src/main/java/de/kneitzel/Launcher.java) | [.github/scripts/smoke-launcher.py 10-39](../../.github/scripts/smoke-launcher.py#L10-L39) · Complete |
| PACKAGE-02 | [CefRuntime 191-254](../../src/main/java/de/kneitzel/ui/CefRuntime.java#L191-L254) | [.github/scripts/KvmPackageSmoke.java 93-154](../../.github/scripts/KvmPackageSmoke.java#L93-L154) · Complete |
| PACKAGE-03 | [LocalX11Server 98-131](../../src/main/java/de/kneitzel/runtime/LocalX11Server.java#L98-L131) | [LocalX11ServerTest 50-80](../../src/test/java/de/kneitzel/runtime/LocalX11ServerTest.java#L50-L80) · Complete |

[Return to the handbook](../README.md)
