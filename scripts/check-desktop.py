"""Check About and delayed SFTP export on a reserved desktop."""
import argparse
from pathlib import Path
import platform
import subprocess
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--disposable-desktop", required=True, action="store_true")
parser.add_argument("--offline", action="store_true", help="use cached Maven inputs only")
args = parser.parse_args()
print(platform.platform(), platform.machine(), flush=True)
command = ["java", "scripts/Build.java"]
tests = [("AppLifecycleTest", "aboutClipboardResult"), ("SshIntegrationTest", "delayedNativeExport")]
package = "de.kneitzel"
reports = root / "target/surefire-reports"
permission = "-Dssh.disposableDisplay=true"
if args.offline:
    command.append("-o")
for suite, method in tests:
    report = reports / f"TEST-{package}.{suite}.xml"
    before = report.stat().st_mtime_ns if report.exists() else None
    subprocess.run([*command, "-B", "-ntp", "test", f"-Dtest={suite}#{method}", permission],
                   cwd=root, check=True, timeout=360)
    if not report.exists() or report.stat().st_mtime_ns == before:
        raise SystemExit(f"No fresh test report for {method}")
    cases = ET.parse(report).findall(f"./testcase[@name='{method}']")
    if len(cases) != 1 or any(cases[0].find(tag) is not None for tag in ("skipped", "failure", "error")):
        raise SystemExit(f"Missing, skipped or failed test {method}")
    print(f"PASS {method} ({report.name})", flush=True)
