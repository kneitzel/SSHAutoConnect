#!/bin/bash
# Qualify the packaged JARs, runtime, native helpers and launcher in a disposable copy.
set -euo pipefail
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
image="$tmp/SSHAutoConnect.app"
cp -R target/app/SSHAutoConnect.app "$image"
app="$image/Contents/app"
mkdir "$tmp/check" "$tmp/home"
touch "$tmp/home/.kvm-fixture"
javac -proc:none -cp "$app/*:$app/lib/*" -d "$tmp/check" src/test/java/de/kneitzel/PackagedKvmCheck.java
jar cf "$app/probe.jar" -C "$tmp/check" .
sed -i '' 's/^app.mainclass=de.kneitzel.Launcher$/app.mainclass=de.kneitzel.PackagedKvmCheck\
app.classpath=$APPDIR\/probe.jar/' "$app/SSHAutoConnect.cfg"
grep -q '^app.mainclass=de.kneitzel.PackagedKvmCheck$' "$app/SSHAutoConnect.cfg"
echo "java-options=-Duser.home=$tmp/home" >>"$app/SSHAutoConnect.cfg"
HOME="$tmp/home" "$image/Contents/MacOS/SSHAutoConnect" | tee "$tmp/result"
grep -q '^KVM PASS ' "$tmp/result"
