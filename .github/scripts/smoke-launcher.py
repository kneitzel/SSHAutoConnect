"""Check that the packaged launcher starts and stays alive with an empty profile."""

import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory


launcher = Path(sys.argv[1]).resolve(strict=True)
runner_temp = os.environ.get("RUNNER_TEMP")
# The Windows runner can finish removing extracted JavaFX DLLs after the job.
with TemporaryDirectory(
    prefix="sshautoconnect-launch-",
    dir=runner_temp,
    ignore_cleanup_errors=os.name == "nt" and runner_temp is not None,
) as profile:
    environment = os.environ.copy()
    environment["APPDATA"] = profile
    environment["XDG_CONFIG_HOME"] = profile
    java_options = environment.get("JAVA_TOOL_OPTIONS", "")
    environment["JAVA_TOOL_OPTIONS"] = f'{java_options} -Duser.home="{profile}"'.strip()
    log = Path(profile) / "launcher.log"
    with log.open("wb") as output:
        with subprocess.Popen(
            [str(launcher)], env=environment, stdout=output, stderr=subprocess.STDOUT
        ) as process:
            try:
                exit_code = process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                if os.name == "nt":
                    subprocess.run(
                        ["taskkill", "/F", "/T", "/PID", str(process.pid)], check=True
                    )
                else:
                    process.kill()
            else:
                print(log.read_text(encoding="utf-8", errors="replace"), file=sys.stderr)
                sys.exit(f"{launcher.name} exited during startup with code {exit_code}")
