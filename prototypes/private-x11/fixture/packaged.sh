#!/usr/bin/env bash
# Runs inside the dedicated Xvfb container with the fixture SSH server on loopback.
set -euo pipefail
image=$(realpath "$1")
artifacts=$(realpath -m "$2")
mkdir -p "$artifacts"
home=$(mktemp -d)
app_pid=
cleanup() {
  if [[ -n $app_pid ]]; then kill "$app_pid" 2>/dev/null || true; wait "$app_pid" 2>/dev/null || true; fi
  rm -r "$home"
}
trap cleanup EXIT
mkdir -p "$home"/{.ssh,.config/SSHAutoConnect}
cp /fixture/known "$home/.ssh/known_hosts"
cat > "$home/.config/SSHAutoConnect/config.json" <<'JSON'
{"schemaVersion":3,"profiles":[{"id":"profile-a","name":"Pilot alice","targets":[{"id":"target-a","name":"Pilot alice","hostname":"127.0.0.1","username":"alice","privateKeyPath":"/fixture/key","x11Mode":"PRIVATE"}]},{"id":"profile-b","name":"Pilot bob","targets":[{"id":"target-b","name":"Pilot bob","hostname":"127.0.0.1","username":"bob","privateKeyPath":"/fixture/key","x11Mode":"PRIVATE_UNTRUSTED","rootlessX11":true}]}]}
JSON
# GTK draws the JavaFX windows on this Xvfb instance. The launcher has no system
# forwarding tools on PATH and opens the integrated backend for both profiles.
HOME="$home" XDG_CONFIG_HOME="$home/.config" JAVA_TOOL_OPTIONS="-Duser.home=$home" \
  PATH=/nonexistent "$image/bin/SSHAutoConnect" > "$artifacts/app.log" 2>&1 &
app_pid=$!

wait_for() {
  local elapsed
  for ((elapsed=0;elapsed<100;elapsed++)); do
    if "$@"; then return; fi
    sleep .1
  done
  printf 'Timed out waiting for %s\n' "$*" >&2
  return 1
}
main_window() { xdotool search --onlyvisible --pid "$app_pid" --name '^SSH Auto Connect$'; }
helper_window() { xdotool search --onlyvisible --pid "$1" --name '^WeirdX private display$'; }
helpers() { ps -o pid= -o comm= --ppid "$app_pid" | awk '$2=="WeirdXHelper"{print $1}'; }
helper_count() { [[ $(helpers | wc -l) -eq $1 ]]; }
click() { xdotool windowraise "$1" windowfocus "$1" mousemove --window "$1" "$2" "$3" click 1; }
enter() { xdotool windowfocus "$main" type --clearmodifiers "$1"; xdotool key Return; }
remote() {
  local user=$1
  shift
  ssh -F /dev/null -n -o BatchMode=yes -o StrictHostKeyChecking=yes -o UserKnownHostsFile=/fixture/known \
    -o ConnectTimeout=3 -i /fixture/key "$user@127.0.0.1" "$@"
}
colored_crop() {
  import -window "$1" "$artifacts/$2.png" &&
    [[ $(convert "$artifacts/$2.png" -crop "$3" +repage -format '%k' info:) -ge 2 ]]
}

wait_for main_window >/dev/null
main=$(main_window)
sleep 1
click "$main" 470 192
sleep 1
helper_count 0
click "$main" 450 140
enter 'xmessage -geometry 280x100+20+20 -buttons Cancel:3,Accept:37 -print "Press Accept" > ~/package-message; echo $? > ~/package-status'
wait_for helper_count 1
alice=$(helpers)
test "$(readlink "/proc/$alice/exe")" = "$image/lib/app/weirdx/WeirdXHelper/bin/WeirdXHelper"
wait_for helper_window "$alice" >/dev/null
window=$(helper_window "$alice")
wait_for colored_crop "$window" xmessage 35x10+87+104
click "$window" 110 107
wait_for remote alice 'test -s ~/package-status'
[[ $(remote alice 'cat ~/package-message ~/package-status') == $'Accept\n37' ]]
printf 'xmessage: Accept, exit 37\n'

click "$main" 450 140
enter 'xterm -fn fixed -xrm "XTerm*renderFont:false" -geometry 42x10+10+10 -e sh -c "read value; echo \$value > ~/package-xterm"'
wait_for helper_window "$alice" >/dev/null
window=$(helper_window "$alice")
click "$window" 58 47
xdotool type --delay 80 Fx42
xdotool key Return
wait_for remote alice 'test -s ~/package-xterm'
[[ $(remote alice 'cat ~/package-xterm') == Fx42 ]]
printf 'xterm: Fx42\n'

click "$main" 450 140
enter 'xclock -norender -geometry 140x140+10+10 & display-probe "$DISPLAY" > ~/package-vendor'
wait_for helper_window "$alice" >/dev/null
window=$(helper_window "$alice")
wait_for colored_crop "$window" xclock-before 18x45+17+58
xdotool windowsize "$window" 800 620
wait_for colored_crop "$window" xclock-after 120x190+165+40
[[ $(convert "$artifacts/xclock-after.png" -crop 18x45+17+58 +repage -format '%[fx:minima]' info:) == 1 ]]
printf 'xclock: repaint after resize\n'

click "$main" 50 70
click "$main" 476 17
click "$main" 470 192
sleep 1
click "$main" 450 140
enter 'display-probe "$DISPLAY" > ~/package-vendor; if command -v xwd >/dev/null && xdpyinfo -queryExtensions > ~/package-extensions && ! grep -qw SECURITY ~/package-extensions && ! xwd -root -silent >/dev/null 2>&1; then echo restricted; else echo failed; fi > ~/package-policy'
wait_for helper_count 2
bob=$(helpers | awk -v alice="$alice" '$1!=alice')
wait_for remote bob 'test -s ~/package-vendor'
vendor=$(remote bob 'cat ~/package-vendor')
[[ $vendor == VENDOR=WeirdX-* && $vendor != "$(remote alice 'cat ~/package-vendor')" ]]
wait_for remote bob 'test -s ~/package-policy'
[[ $(remote bob 'cat ~/package-policy') == restricted ]]
printf 'untrusted integrated profile: SECURITY management and root image denied\n'
enter 'timeout 25 rootless-client > ~/package-rootless-events'
rootless_window() { xdotool search --all --onlyvisible --pid "$bob" --name "^WeirdX: Rootless $1$"; }
wait_for rootless_window main >/dev/null
wait_for rootless_window dialog >/dev/null
rootless_main=$(rootless_window main)
rootless_dialog=$(rootless_window dialog)
[[ $rootless_main != "$rootless_dialog" ]]
xprop -id "$rootless_dialog" WM_TRANSIENT_FOR | grep -qw "$(printf '0x%x' "$rootless_main")"
ui-events "$rootless_dialog"
wait_for remote bob "grep -qx 'close dialog' ~/package-rootless-events"
ui-events "$rootless_main"
wait_for remote bob "grep -qx 'close main' ~/package-rootless-events"
printf 'configured rootless profile: separate owned stages and both close requests verified\n'
ps -o pid,rss,comm -p "$app_pid,$alice,$bob" | tee "$artifacts/memory.txt"
for helper in "$alice" "$bob"; do
  if lsof -nP -a -p "$helper" -iTCP -sTCP:LISTEN; then exit 1; fi
done

# Close the first X11 tab. The second keeps its original connection and helper.
click "$main" 493 53
import -window "$main" "$artifacts/tabs.png"
click "$main" 587 53
wait_for helper_count 1
[[ $(helpers) == "$bob" ]]
click "$main" 478 53

click "$main" 450 140
enter 'display-probe "$DISPLAY" > ~/package-survived'
wait_for remote bob 'test -s ~/package-survived'
[[ $(remote bob 'cat ~/package-survived') == "$vendor" ]]
click "$main" 551 17
stopped() { ! kill -0 "$app_pid" 2>/dev/null; }
wait_for stopped
wait "$app_pid"
app_pid=
test ! -d "/proc/$bob"
printf 'Independent profiles, surviving display ID, and helper cleanup verified.\n'
