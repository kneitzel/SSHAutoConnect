#!/usr/bin/env bash
# Qualify OpenSSH against an authenticated, disposable X.Org server.
set -euo pipefail
state=$(mktemp -d)
server=()
owner=
cleanup() {
  if [[ -n $owner ]]; then kill "$owner" 2>/dev/null || true; wait "$owner" 2>/dev/null || true; fi
  for x in "${server[@]}"; do kill "$x" 2>/dev/null || true; wait "$x" 2>/dev/null || true; done
  rm -r "$state"
}
trap cleanup EXIT
umask 077
export XAUTHORITY="$state/auth"
touch "$XAUTHORITY"
for number in 78 79; do
  xauth add ":$number" MIT-MAGIC-COOKIE-1 "$(openssl rand -hex 16)"
done
Xvfb :78 -screen 0 640x480x24 -auth "$XAUTHORITY" -nolisten tcp -noreset +extension SECURITY >"$state/xvfb78" 2>&1 &
server+=($!)
Xvfb :79 -screen 0 640x480x24 -auth "$XAUTHORITY" -nolisten tcp -noreset -extension SECURITY >"$state/xvfb79" 2>&1 &
server+=($!)
for number in 78 79; do
  for ((i=0;i<50;i++)); do
    if xdpyinfo -display ":$number" >/dev/null 2>&1; then break; fi
    sleep .1
  done
  xdpyinfo -display ":$number" >/dev/null
done
ssh=(ssh -F /dev/null -p 22 -i /fixture/key -o BatchMode=yes -o IdentitiesOnly=yes
     -o StrictHostKeyChecking=yes -o UserKnownHostsFile=/fixture/known -o GlobalKnownHostsFile=/dev/null)
export DISPLAY=:78
cc -Wall -Werror -o "$state/security-probe" /proof/fixture/security-probe.c -lX11 -lXext
"$state/security-probe" lifecycle
mkfifo "$state/owner-input"
exec 9<>"$state/owner-input"
"$state/security-probe" owner <"$state/owner-input" >"$state/window" &
owner=$!
for ((i=0;i<50;i++)); do
  if [[ -s $state/window ]]; then break; fi
  kill -0 "$owner"
  sleep .1
done
read -r window <"$state/window"
[[ $window =~ ^[0-9]+$ ]]
xdotool keydown Shift_L
"${ssh[@]}" -Y -o ForwardX11Trusted=yes alice@127.0.0.1 security-probe trusted "$window"
"${ssh[@]}" -X -o ForwardX11Trusted=no bob@127.0.0.1 security-probe untrusted "$window"
xdotool keyup Shift_L
DISPLAY=:79 "${ssh[@]}" -X -o ForwardX11Trusted=no bob@127.0.0.1 'test -z "$DISPLAY"'
printf 'OpenSSH withheld forwarding when the destination did not support SECURITY\n'
