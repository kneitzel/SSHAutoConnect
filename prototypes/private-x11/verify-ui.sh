#!/usr/bin/env bash
# Use a dedicated desktop and SSH server; native input stays inside the test container.
set -euo pipefail
cd "$(dirname "$0")"
proof=$PWD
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
ssh-keygen -q -t ed25519 -N fixture-passphrase -f "$scratch/key"
server_image=$(docker build -q fixture)
ui_image=$(docker build -q -f fixture/Dockerfile.ui fixture)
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
desktop=$(docker run --rm -d --network "container:$sshd" -e DISPLAY=:77 \
  -v "$scratch:/fixture:ro" -v "$fork:/fork:ro" -v "$proof:/proof:ro" \
  -v "${X11_UI_MAVEN_CACHE:-weirdx-ui-maven}:/root/.m2/repository" "$ui_image" \
  Xvfb :77 -screen 0 1700x1200x24 -noreset -nolisten tcp)
docker exec "$desktop" bash -ec '
  mkdir -p /work/{core,helper,proof}
  cd /work
  cp /fork/{pom.xml,COPYING,NOTICE} .
  for mod in core helper; do cp -r /fork/$mod/{src,pom.xml} $mod/; done
  cp -r /proof/{src,pom.xml} proof/
  mvn -B -ntp clean install
'
artifacts="$proof/target/ui-qualification"
mkdir -p "$artifacts"
for scale in 1 2; do
  tests=IsolationTest
  if [[ $scale == 2 ]]; then tests='IsolationTest#remoteDialog+terminalInput+clockResize+nativeEvents'; fi
  docker exec -w /work/proof -e GDK_SCALE="$scale" "$desktop" mvn -B -ntp \
    -Dx11.fixture=/fixture -Dx11.port=22 -Dx11.images=/work/helper/target/app \
    -Dx11.ui=true "-Dtest=$tests" test
  for app in xmessage xclock; do
    docker cp "$desktop:/work/proof/target/$app-${scale}x.png" "$artifacts/"
  done
  docker cp "$desktop:/work/proof/target/surefire-reports/TEST-de.kneitzel.x11probe.IsolationTest.xml" \
    "$artifacts/ssh-${scale}x.xml"
done
