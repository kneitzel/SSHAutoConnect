# Lizenzen und Drittanbieterhinweise / Licenses and third-party notices

## Deutsch

### SSHAutoConnect und Geltungsbereich

Der eigene Quellcode von SSHAutoConnect steht unter der MIT-Lizenz
(Copyright © 2024–2026 Konrad Neitzel). Der vollständige Originaltext steht
in [LICENSE.md](LICENSE.md). Für mitgelieferte Software gelten die jeweiligen
Lizenz- und Copyright-Hinweise. Dieses Dokument beschreibt die direkten und
transitiven Laufzeitabhängigkeiten der Maven-Anwendung sowie die Komponenten
der nativen App-Images. Die Bestandsprüfung verwendet die tatsächlich
ausgelieferten Dateien des Windows-x64-Testbuilds und das macOS-Laufzeitinventar.
Plattformvarianten derselben Bibliothek sind in der gemeinsamen Tabelle
zusammengefasst. Die Originaltexte der Lizenzen sind maßgeblich.

### WeirdX als separates Programm

[WeirdX](https://github.com/kneitzel/WeirdX) ist ein eigenständiges Projekt
und steht unter GPL-2.0-or-later. SSHAutoConnect übernimmt für entsprechend
gepackte Downloads ausschließlich das fertig gebaute
`sshautoconnect-weirdx-standalone.jar` als optionales Zusatzprogramm.
Das JAR enthält den WeirdX-Protokollkern und den eigenständigen X11-Server.
SSHAutoConnect verwendet keine WeirdX-Java-Klassen in seiner eigenen JVM.
Es startet das JAR in einem eigenen Betriebssystemprozess und verwendet
dabei die Java-Laufzeit und die JavaFX-Module aus dem App-Image. Beide
Programme kommunizieren über standardisierte X11-Daten auf einem lokalen
Unix-Domain-Socket. Die gemeinsam genutzten Laufzeitdateien sparen eine zweite
Installation der Runtime. Für die Verteilung wird WeirdX als separates Programm
mit eigener Lizenz behandelt. [GNU-FAQ zur gemeinsamen Verteilung](https://www.gnu.org/licenses/gpl-faq.html#MereAggregation)

Das JAR enthält `META-INF/COPYING` und `META-INF/NOTICE`. Bei der Weitergabe
steht der vollständige korrespondierende WeirdX-Quellcode mit Build-Skripten
als eigener Download neben dem Binärpaket. Für das Windows-Paket mit dem WeirdX-Fenstersymbol
ist dies `WeirdX-standalone-sources.zip` aus Revision
[`f4b95a532e09d4bf9733d61a02651e9f1416df36`](https://github.com/kneitzel/WeirdX/tree/f4b95a532e09d4bf9733d61a02651e9f1416df36).
Die übernommenen historischen Dateien und ihre eigenen Hinweise sind in der
[dateibezogenen WeirdX-Lizenzübersicht](https://github.com/kneitzel/WeirdX/blob/f4b95a532e09d4bf9733d61a02651e9f1416df36/docs/debian-copyright)
aufgeführt.

### Hinweise zur Weitergabe

Die genauen Artefakte des jeweiligen Builds stehen im App-Image unter
`notices/components.properties`, `notices/runtime-dependencies.txt` und
`notices/cef/versions.properties`. Die Lizenztexte für die Java-Laufzeit,
OpenJFX und Chromium liegen in den unten genannten Verzeichnissen. Mehrere
Laufzeit-JARs liefern ihre Texte im JAR mit. Für eine Veröffentlichung sind
auch die Originalhinweise der Bibliotheken ohne solche Einträge beizulegen.
Die Übersicht allein erfüllt keine Pflicht zur Weitergabe von vollständigen
Lizenztexten oder korrespondierendem Quellcode.

## English

### SSHAutoConnect and scope

SSHAutoConnect's own source code is licensed under the MIT License
(copyright © 2024–2026 Konrad Neitzel). The full original text is in
[LICENSE.md](LICENSE.md). Bundled software retains its respective license and
copyright notices. This document covers the Maven application's direct and
transitive runtime dependencies and the components in its native app images.
The inventory was checked against the actual Windows x64 test build and the
macOS runtime inventory. Platform variants of the same library are grouped in
the shared table. The original license texts govern.

### WeirdX as a separate program

[WeirdX](https://github.com/kneitzel/WeirdX) is an independent project
licensed under GPL-2.0-or-later. Downloads that include WeirdX incorporate
only the finished `sshautoconnect-weirdx-standalone.jar` as an optional program.
The JAR contains the WeirdX protocol core and standalone X11 server.
SSHAutoConnect uses no WeirdX Java classes in its own JVM. It starts the JAR
in a separate operating system process using the Java runtime and JavaFX
modules from the app image. The two programs exchange standard X11 data over
a local Unix-domain socket. Sharing the runtime files saves a second runtime
installation. WeirdX is distributed as a separate program under its own
license. [GNU FAQ on aggregation](https://www.gnu.org/licenses/gpl-faq.html#MereAggregation)

The JAR contains `META-INF/COPYING` and `META-INF/NOTICE`. Complete corresponding
WeirdX source, including its build scripts, is offered separately alongside the
binary package. For the Windows package with the WeirdX window icon, the archive is
`WeirdX-standalone-sources.zip` from revision
[`f4b95a532e09d4bf9733d61a02651e9f1416df36`](https://github.com/kneitzel/WeirdX/tree/f4b95a532e09d4bf9733d61a02651e9f1416df36).
The [WeirdX file-level copyright and license inventory](https://github.com/kneitzel/WeirdX/blob/f4b95a532e09d4bf9733d61a02651e9f1416df36/docs/debian-copyright)
covers the retained historical files and their individual notices.

### Redistribution information

Build-specific artifacts are recorded in `notices/components.properties`,
`notices/runtime-dependencies.txt` and `notices/cef/versions.properties`
inside the app image. The locations below contain the license texts for the
Java runtime, OpenJFX and Chromium. Some runtime JARs carry their own texts.
Release distributions must also include the original notices for libraries
that omit them from their JARs. This inventory does not by itself satisfy
obligations to supply complete license texts or corresponding source.

## Java-Laufzeitabhängigkeiten / Java runtime dependencies

Die Namen, Versionen und Lizenzkennungen gelten in beiden Sprachen.
The same artifact names, versions and license identifiers apply in both languages.

| Maven-Gruppe und Module / Maven group and modules | Version | Lizenz / License and source |
| --- | --- | --- |
| `at.favre.lib` · `hkdf` | 1.1.0 | [Apache-2.0](https://github.com/patrickfav/hkdf) |
| `com.github.hypfvieh` · `dbus-java-core`, `dbus-java-transport-native-unixsocket` | 4.2.1 | [MIT](https://github.com/hypfvieh/dbus-java/blob/dbus-java-parent-4.2.1/LICENSE) |
| `com.github.javakeyring` · `java-keyring` | 1.0.4 | [BSD-3-Clause](https://github.com/javakeyring/java-keyring) |
| `com.github.mwiede` · `jsch` | 2.28.8 | [BSD-3-Clause](https://github.com/mwiede/jsch), BSD-3-Clause for JZlib / für JZlib, ISC for jBCrypt / für jBCrypt. See / siehe `META-INF/LICENSE*.txt`. |
| `com.google.code.findbugs` · `jsr305` | 3.0.2 | [Apache-2.0, Maven POM](https://central.sonatype.com/artifact/com.google.code.findbugs/jsr305/3.0.2) |
| `com.google.code.gson` · `gson` | 2.13.2 | [Apache-2.0](https://github.com/google/gson) |
| `com.google.errorprone` · `error_prone_annotations` | 2.41.0 | [Apache-2.0](https://github.com/google/error-prone) |
| `com.helger.commons` · `ph-annotations`, `ph-base`, `ph-cache`, `ph-collection`, `ph-io`, `ph-mime`, `ph-statistics`, `ph-text`, `ph-typeconvert` | 12.5.1 | [Apache-2.0](https://github.com/phax/ph-commons) |
| `com.helger` · `ph-css` | 8.2.3 | [Apache-2.0](https://github.com/phax/ph-css) |
| `com.hierynomus` · `asn-one` | 0.6.0 | [Apache-2.0](https://github.com/hierynomus/asn-one) |
| `com.hierynomus` · `sshj` | 0.41.2 | [Apache-2.0](https://github.com/hierynomus/sshj) |
| `com.techsenger.ceffx` · `ceffx-core` | 1.0.0-20261112.230452-99 | [BSD-3-Clause, CEFFX and JCEF notices](https://github.com/techsenger/ceffx/blob/main/LICENSE.txt). Copy / Kopie in `notices/cef/CEFFX-LICENSE.txt`. |
| `com.twelvemonkeys.common` · `common-image`, `common-io`, `common-lang` | 3.15.3 | [BSD-3-Clause](https://github.com/haraldk/TwelveMonkeys/blob/twelvemonkeys-3.15.3/LICENSE.txt) |
| `com.twelvemonkeys.imageio` · `imageio-core`, `imageio-metadata`, `imageio-webp` | 3.15.3 | [BSD-3-Clause](https://github.com/haraldk/TwelveMonkeys/blob/twelvemonkeys-3.15.3/LICENSE.txt), including / mit [Brooss VP8 attribution / Zuschreibung](https://github.com/haraldk/TwelveMonkeys/blob/twelvemonkeys-3.15.3/imageio/imageio-webp/src/main/java/com/twelvemonkeys/imageio/plugins/webp/vp8/VP8Frame.java). |
| `de.neitzel.jediterm` · `jeditermfx-core`, `jeditermfx-ui` | 2.0.0 | [Apache-2.0 with upstream runtime exception / mit Upstream-Laufzeitausnahme](https://github.com/kneitzel/JediTermFX/blob/03e7d5ba9049f6eacbb905a6a8747139bae9d84d/LICENSE-APACHE-2.0.txt) OR [LGPL-3.0](https://github.com/kneitzel/JediTermFX/blob/03e7d5ba9049f6eacbb905a6a8747139bae9d84d/LICENSE-LGPL-3.txt). Apache option / Apache-Option. Fork includes / Fork enthält [jVT220 attribution / Zuschreibung](https://github.com/kneitzel/JediTermFX/blob/03e7d5ba9049f6eacbb905a6a8747139bae9d84d/jeditermfx-core/src/main/java/com/techsenger/jeditermfx/core/emulator/charset/packageinfo.txt). |
| `de.neitzel.lib` · `core`, `data-grid`, `fx`, `fx-injection`, `fx-rdp`, `injection`, `rdp` | 1.0.11-SNAPSHOT | [MIT, source revision / Quellrevision `29092cd`](https://github.com/kneitzel/NeitzelLib/blob/29092cdbff3a3098b07db437224de3e8570e5620/LICENSE.md) |
| `de.swiesend` · `secret-service` | 1.8.1-jdk17 | [MIT](https://github.com/swiesend/secret-service/blob/v1.8.1-jdk17/LICENSE) |
| `io.xpipe` · `vernacular` | 1.21 | [MIT](https://github.com/xpipe-io/vernacular-vnc) |
| `jakarta.inject` · `jakarta.inject-api` | 2.0.1 | [Apache-2.0, Maven POM](https://central.sonatype.com/artifact/jakarta.inject/jakarta.inject-api/2.0.1). See / siehe `META-INF/NOTICE.md`. |
| `net.java.dev.jna` · `jna`, `jna-platform` | 5.19.1 | [Apache-2.0 OR LGPL-2.1-or-later](https://github.com/java-native-access/jna#license). Apache option / Apache-Option. Native libffi notices apply separately / separate Hinweise für natives libffi. |
| `org.bouncycastle` · `bcpkix-jdk18on`, `bcprov-jdk18on`, `bcutil-jdk18on` | 1.84 | [Bouncy Castle Licence (MIT)](https://github.com/bcgit/bc-java/blob/r1rv84/LICENSE.html) |
| `org.javassist` · `javassist` | 3.28.0-GA | [Apache-2.0 OR LGPL-2.1 OR MPL-1.1](https://central.sonatype.com/artifact/org.javassist/javassist/3.28.0-GA). Apache option / Apache-Option. |
| `org.jetbrains` · `annotations` | 24.0.1 | [Apache-2.0](https://github.com/JetBrains/java-annotations) |
| `org.jetbrains.kotlin` · `kotlin-stdlib` | 2.4.20 | [Apache-2.0](https://github.com/JetBrains/kotlin) |
| `org.jetbrains.pty4j` · `pty4j` | 0.14.0 | [EPL-1.0](https://central.sonatype.com/artifact/org.jetbrains.pty4j/pty4j/0.14.0). See the native components below / siehe native Komponenten unten. |
| `org.jsoup` · `jsoup` | 1.23.2 | [MIT](https://jsoup.org/license) |
| `org.jspecify` · `jspecify` | 1.0.0 | [Apache-2.0](https://github.com/jspecify/jspecify) |
| `org.openjfx` · `javafx-base`, `javafx-controls`, `javafx-fxml`, `javafx-graphics`, `javafx-media`, `javafx-web`, `jdk-jsobject` | 27.0.1.1 | [GPL-2.0-only WITH Classpath-exception-2.0](https://github.com/openjdk/jfx27u/blob/27.0.1.1-ga/LICENSE). See / siehe `notices/openjfx/`. |
| `org.reflections` · `reflections` | 0.10.2 | [Apache-2.0 OR WTFPL, Maven POM](https://central.sonatype.com/artifact/org.reflections/reflections/0.10.2). Apache option / Apache-Option. |
| `org.slf4j` · `slf4j-api`, `slf4j-simple` | 2.0.9, 2.0.17 | [MIT](https://www.slf4j.org/license.html) |
| `pt.davidafsilva.apple` · `jkeychain` | 1.1.0 | [BSD-2-Clause](https://github.com/davidafsilva/jkeychain). Includes the macOS binary / enthält das macOS-Binary `osxkeychain.so`. |

Die Versionsangaben sind ein geprüfter Stand. Die erzeugte Inventarliste
im jeweiligen Paket ist für dessen exakte Versionen maßgeblich.
These versions describe the audited build. Consult each package's generated
inventory for its exact versions.

Die Apache-Laufzeitausnahme von JediTermFX betrifft beim Kompilieren
eingebettete Teile. Die als eigene JARs ausgelieferten JediTermFX-Module
benötigen weiterhin den Lizenztext und die zutreffenden Zuschreibungen.
JediTermFX's Apache runtime exception applies to portions embedded during
compilation. The standalone JediTermFX JARs still require the license text
and applicable attributions.

## Laufzeit und native Komponenten / Runtime and native components

| Komponente / Component | Lizenz und Nachweis / License and evidence |
| --- | --- |
| OpenJDK, per `jlink` erzeugte Laufzeit und Launcher / runtime and launcher produced with `jlink` | GPL-2.0-only with applicable Classpath and Assembly exceptions / mit den jeweils anwendbaren Classpath- und Assembly-Ausnahmen. Module notices / Modulhinweise in `runtime/legal/` bzw. / or the equivalent directory within the macOS bundle. Windows test build / Windows-Testbuild: Eclipse Temurin 25.0.5.1+2, [exact source / exakter Quellcode](https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk-sources_25.0.5.1_2.tar.gz). Other builds use the recorded JDK vendor and version / für andere Builds gelten der dokumentierte JDK-Anbieter und dessen Version. |
| OpenJFX native graphics, media and WebView / native Grafik, Medien und WebView | Original third-party terms in / Originalbedingungen in `notices/openjfx/`, including / darunter JPEG, Mesa, PipeWire, GLib, GStreamer, libffi, DirectShow, ICU, libxml2, libxslt and WebKit. [Exact OpenJFX source and module notices / exakter Quellcode und Modulhinweise](https://github.com/openjdk/jfx27u/tree/27.0.1.1-ga). The WebKit and GStreamer notices include LGPL terms / die Hinweise für WebKit und GStreamer enthalten LGPL-Bedingungen. |
| CEFFX and JCEF native bridge and helpers / native Bridge und Hilfsprogramme | BSD-3-Clause, `notices/cef/CEFFX-LICENSE.txt`. Native artifact / Nativartefakt `1.0.0-20261112.230452-98`. The app builds a patched bridge on macOS / unter macOS baut die App eine angepasste Bridge. [Patch and build script / Patch und Build-Skript](https://github.com/kneitzel/SSHAutoConnect/tree/9a8fafe/src/main/packaging/cef). |
| Chromium Embedded Framework and Chromium | CEF BSD-3-Clause in `notices/cef/CEF-LICENSE.txt`. Chromium and bundled third-party components have their own terms in / Chromium und enthaltene Drittkomponenten haben eigene Bedingungen in `notices/cef/Chromium-CREDITS.html`. Build / Stand `146.0.10+g8219561+chromium-146.0.7680.179`. [CEF source / Quellcode](https://github.com/chromiumembedded/cef/tree/8219561) · [Chromium source and pinned third-party revisions / Quellcode und referenzierte Drittanbieterrevisionen](https://github.com/chromium/chromium/blob/146.0.7680.179/DEPS). |
| Chromium graphics and codec components / Grafik- und Codec-Komponenten | ANGLE, SwiftShader, Vulkan Loader, FFmpeg and OpenH264 are listed in / sind in `Chromium-CREDITS.html` aufgeführt. The FFmpeg notices include LGPL-2.1-or-later terms / die FFmpeg-Hinweise enthalten LGPL-2.1-or-later. [FFmpeg source pinned by Chromium / von Chromium referenzierter Quellcode](https://chromium.googlesource.com/chromium/third_party/ffmpeg/+/ae11d2ba5c835b822a61d6a99eeb853ca30d41d8/). |
| Windows CEF DirectX Shader Compiler `dxcompiler.dll` | University of Illinois/NCSA license and upstream third-party terms / Lizenz der University of Illinois (NCSA) und Drittanbieterbedingungen. [Pinned DXC license / Lizenz](https://github.com/microsoft/DirectXShaderCompiler/blob/907ddace203afad066242f3c1b1b59e86dbb34ee/LICENSE.TXT) · [Pinned DXC notices / Drittanbieterhinweise](https://github.com/microsoft/DirectXShaderCompiler/blob/907ddace203afad066242f3c1b1b59e86dbb34ee/ThirdPartyNotices.txt). |
| Windows CEF `d3dcompiler_47.dll`, `dxil.dll` and Microsoft VC++/UCRT in OpenJDK and OpenJFX | Microsoft redistributables under applicable Microsoft terms / Microsoft-Binärdateien unter den anwendbaren Microsoft-Vertriebsbedingungen. The two CEF files come from the Windows SDK / die beiden CEF-Dateien stammen aus dem Windows SDK. [CEF Windows redistribution notes / Windows-Vertriebshinweise](https://github.com/chromiumembedded/cef/blob/8219561/tools/distrib/win/README.redistrib.txt) · [Microsoft Visual C++ redistribution](https://learn.microsoft.com/en-us/visualstudio/releases/2022/redistribution) · [Microsoft UCRT deployment](https://learn.microsoft.com/en-us/cpp/windows/universal-crt-deployment). |
| Pty4J native code and Windows console helpers / nativer Code und Windows-Konsolenprogramme | Pty4J native code including / nativer Pty4J-Code einschließlich `win-helper.dll` and `cyglaunch.exe`: EPL-1.0 and upstream constituent notices / und Hinweise der übernommenen Bestandteile. [Verified matching Pty4J source, LICENSE and NOTICE / verifizierter passender Quellcode mit LICENSE und NOTICE](https://github.com/JetBrains/pty4j/tree/7dd1378d167cb451fe6c50f4b73e129ec2925897). Microsoft `OpenConsole.exe` and `conpty.dll`: [Windows Terminal v1.24.11911.0, MIT](https://github.com/microsoft/terminal/blob/v1.24.11911.0/LICENSE) and / und [NOTICE.html in the upstream archive / im Upstream-Archiv](https://github.com/microsoft/terminal/releases/download/v1.24.11911.0/Microsoft.WindowsTerminal_1.24.11911.0_x64.zip). `winpty.dll` and `winpty-agent.exe`: [WinPTY, MIT](https://github.com/rprichard/winpty/blob/master/LICENSE), [JetBrains build provenance / Herkunft des JetBrains-Builds](https://github.com/JetBrains/pty4j/commit/663a825b0fd5dce7a32d171c05f288d80b20310c). |
| JNA native bindings, bundled libffi 3.4.4 / native JNA-Anbindung, mitgeliefertes libffi 3.4.4 | JNA native bindings follow JNA's licensing / für den nativen JNA-Code gilt die JNA-Lizenz. [libffi copyright and MIT terms in JNA 5.19.1 / Copyright und MIT-Bedingungen für libffi](https://github.com/java-native-access/jna/blob/5.19.1/native/libffi/LICENSE). |

## Prüfbefunde / Audit findings

### Deutsch

- **Lizenztexte.** Der geprüfte Windows-Build enthält die OpenJDK-, OpenJFX-,
  CEF- und Chromium-Hinweise. Einige JARs enthalten keinen eigenen vollständigen
  Lizenztext. Das betrifft unter anderem NeitzelLib, JediTermFX, Pty4J,
  TwelveMonkeys, Java Keyring, D-Bus Java und Secret Service. JNA enthält
  einen Verweis auf seine Lizenzoptionen, aber im geprüften JAR keinen
  separaten libffi-Hinweis. Das Chromium-Credits-Dokument deckt DXC nicht ab.
  Diese Originaltexte und Drittanbieterhinweise müssen bei der Weitergabe
  über die Begleitdokumentation oder eine andere geeignete Form mitgeliefert
  werden.
- **Korrespondierender Quellcode.** Das exakte WeirdX-Quellarchiv liegt im
  geprüften Testartefakt vor. Der Paketinhalt enthielt noch keinen Hinweis auf
  die genauen Temurin-Quellen. Der Link oben bezeichnet deren Release. Bei
  Weitergabe von Pty4J ist der passende Quellcode einschließlich der nativen
  Teile über eine übliche Austauschmöglichkeit zugänglich zu machen.
  Bei OpenJFX und Chromium sind die lizenzpflichtigen LGPL-Bestandteile
  einschließlich ihrer konkreten Build-Konfiguration und der anwendbaren
  Voraussetzungen für Austausch oder Relinking zu berücksichtigen. Ein
  Credits-HTML allein deckt diese Pflichten nicht ab.
  [Eclipse-FAQ](https://www.eclipse.org/legal/epl/faq/) · [FFmpeg-Weitergabe](https://ffmpeg.org/legal.html)
- **Microsoft-Binärdateien.** Die Microsoft-Dateien sind separat von den
  Open-Source-Lizenzen der liefernden Bibliotheken zu betrachten. Die genaue
  Berechtigung und die Weitergabebedingungen für die konkreten Windows-SDK-,
  MSVC- und UCRT-Dateien sind für einen öffentlichen Release zu bestätigen.
  [Microsoft-Weitergabebedingungen](https://learn.microsoft.com/en-us/visualstudio/releases/2022/redistribution)

### English

- **License texts.** The audited Windows build contains OpenJDK, OpenJFX,
  CEF and Chromium notices. Some JARs omit their full license texts, including
  NeitzelLib, JediTermFX, Pty4J, TwelveMonkeys, Java Keyring, D-Bus Java and
  Secret Service. The audited JNA JAR points to its license options and omits
  a separate libffi notice. Chromium Credits does not cover DXC. Retain the
  original texts and third-party notices in the accompanying documentation
  or another suitable form when redistributing.
- **Corresponding source.** The audited test artifact provides the exact
  WeirdX source archive. The app image did not include a pointer to the exact
  Temurin source, which is identified above. When distributing Pty4J, make its
  matching source, including the native parts, available through a customary
  means of software exchange. For OpenJFX and Chromium, address the LGPL
  components' actual build configuration and applicable replacement or
  relinking requirements. A credits HTML file alone does not satisfy those
  obligations. [Eclipse FAQ](https://www.eclipse.org/legal/epl/faq/) · [FFmpeg redistribution](https://ffmpeg.org/legal.html)
- **Microsoft binaries.** The Microsoft files have separate terms from those
  of the open-source libraries that supply them. Confirm redistribution
  rights and conditions for the specific Windows SDK, MSVC and UCRT files
  before a public release. [Microsoft redistribution terms](https://learn.microsoft.com/en-us/visualstudio/releases/2022/redistribution)

## Build- und Systemwerkzeuge / Build and system tools

Die beigestellten Maven-Wrapper-Dateien und das verwendete Apache Maven
stehen unter Apache-2.0. Lombok (MIT) ist eine Build-Abhängigkeit.
JUnit (EPL-2.0) und Apache MINA SSHD (Apache-2.0) sind Testabhängigkeiten.
OpenSSH, `xauth`, `xdpyinfo` und externe Terminal-Programme werden bei Bedarf
aus der Systeminstallation verwendet. Sie sind keine Bestandteile des App-Images.

The checked-in Maven Wrapper files and Apache Maven used for the build are
licensed under Apache-2.0. Lombok (MIT) is a build dependency. JUnit
(EPL-2.0) and Apache MINA SSHD (Apache-2.0) are test dependencies. OpenSSH,
`xauth`, `xdpyinfo` and external terminal programs come from the host system
when needed. They are outside the app image.
