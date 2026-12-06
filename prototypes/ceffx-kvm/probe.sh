#!/bin/sh
set -eu

if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
    echo "Expected macOS CEF directory and optional device URL." >&2
    exit 2
fi

runtime=$(cd "$1" && pwd)
prototype=$(cd "$(dirname "$0")" && pwd)
project=$(cd "$prototype/../.." && pwd)
endpoint=${2:-http://127.0.0.1:19232/}
local_scratch=$(mktemp -d)
probe_pid=
sender_pid=

cleanup() {
    if [ -n "$probe_pid" ]; then kill "$probe_pid" 2>/dev/null || true; fi
    if [ -n "$sender_pid" ]; then kill "$sender_pid" 2>/dev/null || true; fi
    rm -rf "$local_scratch"
}
trap cleanup EXIT INT TERM

cd "$project"
java scripts/Build.java dependency:build-classpath "-Dmdep.outputFile=$local_scratch/classpath"
if [ "$#" -eq 1 ]; then
    python3.12 -m venv "$local_scratch/venv"
    "$local_scratch/venv/bin/python" -m pip install --only-binary=:all: aiortc==1.17.2 av==19.0.2
    "$local_scratch/venv/bin/python" "$prototype/h264-peer.py" > "$local_scratch/sender.log" 2>&1 &
    sender_pid=$!
fi
java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$runtime/Lib" \
    -cp "$(cat "$local_scratch/classpath")" "$prototype/CeffxProbe.java" "$runtime" 19231 \
    > "$local_scratch/ceffx.log" 2>&1 &
probe_pid=$!
for attempt in $(seq 1 25); do
    if curl --fail --silent http://127.0.0.1:19231/json/list | grep -q webSocketDebuggerUrl; then
        node "$prototype/webrtc-probe.mjs" 19231 "$endpoint"
        exit
    fi
    sleep 1
done
cat "$local_scratch/ceffx.log" >&2
exit 1
