#!/bin/sh
# Probe actual X11 applications on the display supplied by an authenticated SSH fixture.
set -eu
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
export LC_ALL=C
printf 'Remote packages\n'
dpkg-query -W twm xclip zenity qterminal libgtk-3-0 libqt5gui5
printf 'Extension and screen information\n'
xdpyinfo | sed -n '/number of extensions:/,/default screen number:/p'
xdpyinfo -queryExtensions >"$scratch/extensions"
for extension in SECURITY RENDER SHAPE BIG-REQUESTS XKEYBOARD RANDR XFIXES XInputExtension Composite MIT-SHM DRI2 DRI3 GLX; do
    if grep -Eq "^ +${extension}( |$)" "$scratch/extensions"; then
        printf '%s present\n' "$extension"
    else
        printf '%s absent\n' "$extension"
    fi
done

copy_selection() {
    timeout 25 xclip -selection clipboard -in -verbose "$scratch/input" >"$scratch/xclip.out" 2>&1 &
    writer=$!
    sleep .25
    for attempt in 1 2; do
        if timeout 10 xclip -selection clipboard -out >"$scratch/output" 2>"$scratch/xclip.read"; then
            if cmp -s "$scratch/input" "$scratch/output"; then
                printf 'Selection %s bytes matched\n' "$(wc -c <"$scratch/input")"
                kill "$writer" 2>/dev/null || true
                wait "$writer" 2>/dev/null || true
                return
            fi
        fi
        kill -0 "$writer" 2>/dev/null || break
        sleep .1
    done
    printf 'Selection %s bytes failed, received %s bytes\n' "$(wc -c <"$scratch/input")" "$(wc -c <"$scratch/output")"
    cat "$scratch/xclip.out" "$scratch/xclip.read"
    kill "$writer" 2>/dev/null || true
    wait "$writer" 2>/dev/null || true
}
printf 'WeirdX clipboard fixture\n' >"$scratch/input"
copy_selection
dd if=/dev/zero bs=1024 count=160 status=none | tr '\000' 's' >"$scratch/input"
copy_selection

probe_window_manager() {
    timeout 6 twm -f /dev/null >"$scratch/twm" 2>&1 &
    manager=$!
    sleep .5
    timeout 4 xmessage -geometry 240x100+20+20 -name ticket08wm Fixture >"$scratch/athena" 2>&1 &
    client=$!
    sleep .7
    if kill -0 "$manager" 2>/dev/null && xprop -name ticket08wm WM_STATE >"$scratch/wm-state" 2>&1 &&
        grep -q 'Normal' "$scratch/wm-state"; then
        printf 'twm, Athena and WM_STATE Normal passed\n'
    else
        printf 'twm window management failed\n'
    fi
    cat "$scratch/twm" "$scratch/wm-state" "$scratch/athena" 2>/dev/null || true
    kill "$client" "$manager" 2>/dev/null || true
    wait "$client" "$manager" 2>/dev/null || true
}
probe_window_manager
