#!/bin/bash
# Run on Linux (or WSL) in a checkout: builds the app and wraps it in our setup script.
set -euo pipefail
cd "$(dirname "$0")/.."
out="$(realpath -m "${1:-dist}")"; mkdir -p "$out"
version=$(sed -n 's/^magpie.version=//p' gradle.properties | tr -d '\r')
arch=$(uname -m); case "$arch" in x86_64) name=x64;; aarch64) name=arm64;; *) echo "$arch?" >&2; exit 1;; esac
bash ./gradlew :desktop:createDistributable --configure-on-demand -q
app=desktop/build/compose/binaries/main/app/Magpie
f="$out/Magpie_${version}_linux_$name.run"
{ tr -d '\r' < installer/linux/setup.sh | sed "s/@VERSION@/$version/; s/@ARCH@/$arch/g"; tar -C "$app" --owner=0 --group=0 -cz .; } > "$f"
chmod +x "$f"; ls -la "$f"
