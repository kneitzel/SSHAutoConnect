#!/usr/bin/env bash
# Run only against an ephemeral local sshd. No user's SSH config or credentials are loaded.
set -euo pipefail
cd "$(dirname "$0")"
proof_dir=$PWD
app_dir=$(cd ../.. && pwd)
fork_dir=${WEIRDX_CHECKOUT:-"$app_dir/../WeirdX"}
cache_dir=${X11_MAVEN_CACHE:-"$app_dir/.build/private-x11-repository"}
scratch=$(mktemp -d)
container_id=
cleanup() {
  if [[ -n $container_id ]]; then docker rm -f "$container_id" >/dev/null 2>&1 || true; fi
  rm -rf "$scratch"
}
trap cleanup EXIT
umask 077
ssh-keygen -q -t ed25519 -N fixture-passphrase -f "$scratch/key"
image=$(docker build -q fixture)
container_id=$(docker run --rm -d -p 127.0.0.1::22 --mount "type=bind,src=$scratch/key.pub,dst=/fixture/key.pub,readonly" "$image")
port=$(docker port "$container_id" 22/tcp | cut -d: -f2)
for ((i=0;i<60;i++)); do
  if docker exec "$container_id" test -s /tmp/fixture-host.pub && nc -z 127.0.0.1 "$port"; then break; fi
  sleep 0.25
done
write_host_entry() {
  printf '[127.0.0.1]:%s ' "$port"
  cat
}
docker exec "$container_id" cat /tmp/fixture-host.pub | write_host_entry > "$scratch/known"
write_host_entry < "$scratch/key.pub" > "$scratch/changed"
touch "$scratch/unknown"
openssl rand -hex 24 > "$scratch/interactive"
{ printf 'interactive:'; cat "$scratch/interactive"; } | docker exec -i "$container_id" chpasswd
(cd "$fork_dir" && ./mvnw -q -Dmaven.repo.local="$cache_dir" clean verify)
image="$fork_dir/sshautoconnect-weirdx/target/app"
launcher="$image/SSHAutoConnect-WeirdX/bin/SSHAutoConnect-WeirdX"
if [[ $(uname) == Darwin ]]; then
  launcher="$image/SSHAutoConnect-WeirdX.app/Contents/MacOS/SSHAutoConnect-WeirdX"
fi
"$app_dir/mvnw" -f "$proof_dir/pom.xml" -Dmaven.repo.local="$cache_dir" \
  --batch-mode --no-transfer-progress -Dx11.fixture="$scratch" -Dx11.port="$port" -Dx11.launcher="$launcher" clean verify
