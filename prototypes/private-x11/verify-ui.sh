#!/usr/bin/env bash
# Use a dedicated desktop and SSH server; native input stays inside the test container.
set -euo pipefail
cd "$(dirname "$0")"
proof=$PWD
mode=${1:-helper}
if [[ $mode != helper && $mode != --tabs && $mode != --package && $mode != --extensions && $mode != --rootless ]]; then
  printf 'Usage: %s [--tabs|--package|--extensions|--rootless]\n' "$0" >&2
  exit 2
fi
app=$(cd ../.. && pwd)
fork=$(cd "${WEIRDX_CHECKOUT:-../../../WeirdX}" && pwd)
scratch=$(mktemp -d)
sshd=
desktop=
cleanup() {
  if [[ -n $desktop ]]; then docker rm -f "$desktop" >/dev/null || true; fi
  if [[ -n $sshd ]]; then docker rm -f "$sshd" >/dev/null || true; fi
  rm -rf "$scratch"
}
trap cleanup EXIT
umask 077
passphrase=fixture-passphrase
if [[ $mode != helper ]]; then passphrase=; fi
ssh-keygen -q -t ed25519 -N "$passphrase" -f "$scratch/key"
if [[ $mode == --extensions ]]; then
  server_image=$(docker build -q --target extensions fixture)
  ui_image=$(docker build -q --target extensions -f fixture/Dockerfile.ui fixture)
else
  if [[ $mode == --rootless ]]; then
    server_image=$(docker build -q --target rootless fixture)
  else
    server_image=$(docker build -q fixture)
  fi
  ui_image=$(docker build -q -f fixture/Dockerfile.ui fixture)
fi
sshd=$(docker run --rm -d -v "$scratch/key.pub:/fixture/key.pub:ro" "$server_image")
for ((i=0;i<60;i++)); do
  if docker exec "$sshd" test -s /tmp/fixture-host.pub; then break; fi
  sleep 0.25
done
{ printf '127.0.0.1 '; docker exec "$sshd" cat /tmp/fixture-host.pub; } > "$scratch/known"
{ printf '127.0.0.1 '; cat "$scratch/key.pub"; } > "$scratch/changed"
touch "$scratch/unknown"
openssl rand -hex 24 > "$scratch/interactive"
{ printf 'interactive:'; cat "$scratch/interactive"; } | docker exec -i "$sshd" chpasswd
desktop=$(docker run --rm --init -d --network "container:$sshd" -e DISPLAY=:77 \
  -v "$scratch:/fixture:ro" -v "$fork:/fork:ro" -v "$proof:/proof:ro" -v "$app:/app:ro" \
  -v "${X11_UI_MAVEN_CACHE:-weirdx-ui-maven}:/root/.m2/repository" "$ui_image" \
  Xvfb :77 -screen 0 1700x1200x24 -noreset -nolisten tcp)
docker exec "$desktop" bash -ec '
  mkdir -p /work/WeirdX/{core,helper,sshautoconnect-weirdx}
  cd /work/WeirdX
  cp /fork/{pom.xml,COPYING,NOTICE} .
  for module in core helper sshautoconnect-weirdx; do
    cp -R /fork/$module/{src,pom.xml} "$module/"
  done
  mvn -B -ntp clean verify
'
launcher=/work/WeirdX/sshautoconnect-weirdx/target/app/SSHAutoConnect-WeirdX/bin/SSHAutoConnect-WeirdX
if [[ $mode == --package ]]; then
  result=0
  docker exec -e SSHAUTOCONNECT_WEIRDX="$launcher" "$desktop" bash -ec '
    mkdir -p /work/SSHAutoConnect
    cd /work/SSHAutoConnect
    cp -R /app/{.mvn,pom.xml,LICENSE.md,THIRD-PARTY-LICENSES.md,scripts,src} .
    java scripts/Build.java -Dmaven.repo.local=/root/.m2/repository clean verify
    bash /proof/fixture/packaged.sh target/app/SSHAutoConnect /work/package-evidence "$SSHAUTOCONNECT_WEIRDX"
  ' || result=$?
  mkdir -p "$proof/target/package-qualification"
  if docker exec "$desktop" test -d /work/package-evidence; then
    docker cp "$desktop:/work/package-evidence/." "$proof/target/package-qualification/"
  fi
  exit "$result"
fi
if [[ $mode == --tabs ]]; then
  docker exec -e SSHAUTOCONNECT_WEIRDX="$launcher" "$desktop" bash -ec '
    mkdir -p /root/.ssh /work/SSHAutoConnect
    cp /fixture/known /root/.ssh/known_hosts
    chmod 600 /root/.ssh/known_hosts
    cd /work/SSHAutoConnect
    cp -r /app/{.mvn,pom.xml,LICENSE.md,THIRD-PARTY-LICENSES.md,scripts,src} .
    java scripts/Build.java -Dmaven.repo.local=/root/.m2/repository -DskipTests package
    test -x "$SSHAUTOCONNECT_WEIRDX"
    cookie=$(openssl rand -hex 16)
    touch /tmp/probe.auth /tmp/empty.auth
    xauth -f /tmp/probe.auth add :78 MIT-MAGIC-COOKIE-1 "$cookie"
    unset cookie
    Xvfb :78 -screen 0 640x480x24 -noreset -nolisten tcp -auth /tmp/probe.auth &
    for i in {1..30}; do test -S /tmp/.X11-unix/X78 && break; sleep .1; done
    XAUTHORITY=/tmp/probe.auth mvn -B -ntp -Dx11.tabs=true -Dx11.tabs.key=/fixture/key \
      -Dtest=X11DisplayChoiceTest,X11TerminalTest test
    mvn -B -ntp -Dx11.tabs=true -Dx11.tabs.key=/fixture/key \
      -Dtest=AppLifecycleTest#twoPrivateX11TabsStartOnDemandAndCloseIndependently test
    mkdir -p target/block-probe target/x11-quit-reports
    cp target/surefire-reports/TEST-de.kneitzel.AppLifecycleTest.xml target/x11-quit-reports/tabs.xml
    cat > target/block-probe/xdpyinfo <<EOF
#!/bin/sh
echo \$\$ > /tmp/x11-quit-probe
exec sleep 60
EOF
    chmod +x target/block-probe/xdpyinfo
    PATH="$PWD/target/block-probe:$PATH" mvn -B -ntp -Dx11.quit.phase=probe \
      -Dx11.tabs.key=/fixture/key -Dtest=AppLifecycleTest#quitCancelsPendingX11 test
    cp target/surefire-reports/TEST-de.kneitzel.AppLifecycleTest.xml target/x11-quit-reports/probe.xml
    mvn -B -ntp -Dx11.quit.phase=login -Dx11.tabs.key=/fixture/key -Dtest=AppLifecycleTest#quitCancelsPendingX11 test
    cp target/surefire-reports/TEST-de.kneitzel.AppLifecycleTest.xml target/x11-quit-reports/login.xml
    cat > target/block-probe/blocked-weirdx <<EOF
#!/bin/sh
echo \$\$ > /tmp/x11-quit-bootstrap
exec sleep 60
EOF
    chmod +x target/block-probe/blocked-weirdx
    SSHAUTOCONNECT_WEIRDX="$PWD/target/block-probe/blocked-weirdx" mvn -B -ntp -Dx11.quit.phase=bootstrap -Dx11.tabs.key=/fixture/key -Dtest=AppLifecycleTest#quitCancelsPendingX11 test
    cp target/surefire-reports/TEST-de.kneitzel.AppLifecycleTest.xml target/x11-quit-reports/bootstrap.xml
  '
  artifacts="$proof/target/ui-qualification"
  mkdir -p "$artifacts"
  docker cp "$desktop:/work/SSHAutoConnect/target/surefire-reports/TEST-de.kneitzel.runtime.X11TerminalTest.xml" "$artifacts/"
  docker cp "$desktop:/work/SSHAutoConnect/target/x11-quit-reports/." "$artifacts/"
  exit
fi
docker exec "$desktop" bash -ec '
  mkdir -p /work/{prototypes/private-x11,src/main/java/de/kneitzel/runtime}
  cd /work
  cp -r /proof/{src,pom.xml} prototypes/private-x11/
  cp /app/src/main/java/de/kneitzel/runtime/{PrivateDisplay,LocalX11Server}.java src/main/java/de/kneitzel/runtime/
  mvn -B -ntp -f prototypes/private-x11/pom.xml -DskipTests clean test
'
artifacts="$proof/target/ui-qualification"
mkdir -p "$artifacts"
if [[ $mode == --rootless ]]; then
  rootless_tests=${X11_ROOTLESS_TESTS:-IsolationTest#rootlessWindows+rootlessGtk+rootlessPopups}
  result=0
  for scale in 1 2; do
    docker exec -w /work/prototypes/private-x11 -e GDK_SCALE="$scale" "$desktop" mvn -B -ntp \
      -Dx11.fixture=/fixture -Dx11.port=22 -Dx11.launcher="$launcher" \
      -Dx11.rootless=true "-Dtest=$rootless_tests" test || result=$?
    docker cp "$desktop:/work/prototypes/private-x11/target/surefire-reports/TEST-de.kneitzel.runtime.IsolationTest.xml" \
      "$artifacts/rootless-${scale}x.xml"
    for window in rootless-gtk-main rootless-gtk-dialog rootless-resize \
      popup-gtk-menu popup-gtk-tooltip popup-qt-menu popup-qt-tooltip; do
      screenshot="/work/prototypes/private-x11/target/$window-${scale}x.png"
      if docker exec "$desktop" test -f "$screenshot"; then
        docker cp "$desktop:$screenshot" "$artifacts/"
      fi
    done
  done
  exit "$result"
fi
if [[ $mode == --extensions ]]; then
  extension_tests=${X11_EXTENSION_TESTS:-IsolationTest#desktopCompatibility+privateSecurity+managedClose+gtkEntry+qtTerminal}
  result=0
  docker exec -w /work/prototypes/private-x11 "$desktop" mvn -B -ntp \
    -Dx11.fixture=/fixture -Dx11.port=22 -Dx11.launcher="$launcher" \
    -Dx11.extensions=true "-Dtest=$extension_tests" test || result=$?
  docker cp "$desktop:/work/prototypes/private-x11/target/surefire-reports/TEST-de.kneitzel.runtime.IsolationTest.xml" \
    "$artifacts/extensions.xml" || true
  for toolkit in gtk qt; do
    screenshot="/work/prototypes/private-x11/target/ticket08-$toolkit.png"
    if docker exec "$desktop" test -f "$screenshot"; then
      docker cp "$desktop:$screenshot" "$artifacts/"
    fi
  done
  docker exec "$desktop" bash /proof/fixture/system-security.sh || result=$?
  exit "$result"
fi
for scale in 1 2; do
  tests=IsolationTest
  if [[ $scale == 2 ]]; then tests='IsolationTest#remoteDialog+terminalInput+clockResize+nativeEvents'; fi
  docker exec -w /work/prototypes/private-x11 -e GDK_SCALE="$scale" "$desktop" mvn -B -ntp \
    -Dx11.fixture=/fixture -Dx11.port=22 -Dx11.launcher="$launcher" \
    -Dx11.ui=true "-Dtest=$tests" test
  for app in xmessage xclock; do
    docker cp "$desktop:/work/prototypes/private-x11/target/$app-${scale}x.png" "$artifacts/"
  done
  docker cp "$desktop:/work/prototypes/private-x11/target/surefire-reports/TEST-de.kneitzel.runtime.IsolationTest.xml" \
    "$artifacts/ssh-${scale}x.xml"
done
