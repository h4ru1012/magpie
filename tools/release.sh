#!/bin/bash
# Builds everything for the version in gradle.properties into dist/release-<version>/ and signs the
# update list. Run in Git Bash on the PC with the key. Nothing is uploaded.
#   tools/release.sh "한 줄 변경 내용"
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="$PATH:$HOME/.cargo/bin"
notes="${1:-}"; version=$(sed -n 's/^magpie.version=//p' gradle.properties | tr -d '\r')
key=private/update-key.pem; [ -f "$key" ] || { echo "$key 가 없습니다"; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "커밋하지 않은 변경이 있습니다"; exit 1; }
out="dist/release-$version"; rm -rf "$out"; mkdir -p "$out"

(cd installer && cargo build --release -q)
linux="$(cygpath -m "$PWD")"; linux="/mnt/$(echo "${linux%%:*}" | tr A-Z a-z)${linux#*:}"
MSYS_NO_PATHCONV=1 wsl -d Ubuntu -e bash -lc "rm -rf ~/magpie-build && git clone -q '$linux' ~/magpie-build && bash ~/magpie-build/tools/build-linux.sh '$linux/$out'; rm -rf ~/magpie-build" > "$out.linux.log" 2>&1 &
job=$!
./gradlew :core:test :desktop:createDistributable :app:assembleRelease :app:assembleDebug -q
installer/target/release/pack.exe installer/target/release/magpie-setup.exe desktop/build/compose/binaries/main/app/Magpie "$version" "$out/Magpie_${version}_windows_x64_setup.exe"
cp app/build/outputs/apk/release/app-arm64-v8a-release.apk "$out/Magpie_${version}_android_arm64.apk"
cp app/build/outputs/apk/debug/app-x86_64-debug.apk "dist/test-$version-x86_64.apk" # emulator only
wait $job || { tr -d '\0' < "$out.linux.log"; exit 1; }
rm -f "$out.linux.log"

VERSION="$version" NOTES="$notes" python - "$out" <<'PY'
import hashlib, io, json, os, sys
out = sys.argv[1]; files = {}
for n in sorted(os.listdir(out)):
    for tag, key in (("windows_x64", "windows-x64"), ("linux_x64", "linux-x64"), ("linux_arm64", "linux-arm64"), ("android_arm64", "android-arm64")):
        if tag in n:
            b = open(os.path.join(out, n), "rb").read()
            files[key] = {"name": n, "size": len(b), "sha256": hashlib.sha256(b).hexdigest()}
assert {"windows-x64", "linux-x64", "android-arm64"} <= files.keys(), files.keys()
d = {"version": os.environ["VERSION"], "notes": os.environ["NOTES"], "files": files}
io.open(os.path.join(out, "latest.json"), "w", encoding="utf-8", newline="\n").write(json.dumps(d, ensure_ascii=False, indent=1))
PY
openssl dgst -sha256 -sign "$key" "$out/latest.json" | base64 -w0 > "$out/latest.json.sig"
ls -la "$out"
