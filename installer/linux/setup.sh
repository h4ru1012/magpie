#!/bin/bash
# Magpie's own setup program for Linux: this script with the app (tar.gz) after the last line.
#   bash Magpie_x_linux.run            install or update, for this user only, no root
#   ~/.local/opt/magpie/uninstall.sh   remove   (--delete-data: settings, logins and tools too)
# --update --wait <pid> --run --dir <folder> are used by the app's own update.
set -euo pipefail
VERSION="@VERSION@"
dir="${HOME}/.local/opt/magpie"; update=; run=; pid=; data=
self="$(readlink -f "$0")"
[ "$(basename "$self")" = uninstall.sh ] && { remove=1; dir="$(dirname "$self")"; } || remove=
while [ $# -gt 0 ]; do case "$1" in
  --dir) dir="$2"; shift;; --wait) pid="$2"; shift;;
  --update) update=1;; --run) run=1;; --silent) ;; --delete-data) data=1;;
  *) echo "?: $1" >&2; exit 2;;
esac; shift; done
dir="$(realpath -m "$dir")"
share="${XDG_DATA_HOME:-$HOME/.local/share}"
desktop="$share/applications/magpie.desktop"
icon="$share/icons/hicolor/512x512/apps/magpie.png"
link="$HOME/.local/bin/magpie"
case "${LANG:-}${LANGUAGE:-}" in *ko*) ko=1;; *) ko=;; esac
say() { if [ -n "$ko" ]; then echo "$1"; else echo "$2"; fi; }
die() { say "$1" "$2" >&2; exit 1; }
start() { (setsid "$dir/bin/Magpie" >/dev/null 2>&1 9>&- &); }
ours() { [ -x "$1/bin/Magpie" ] && [ -f "$1/uninstall.sh" ]; }
# Only what came with the app is ever deleted: the user may keep videos in the same folder.
drop() { rm -rf -- "$1/bin" "$1/lib" "$1/uninstall.sh"; rmdir -- "$1" 2>/dev/null || true; }
keep_others() { local f n t i; while IFS= read -r -d '' f; do
  n="${f##*/}"; t="$2/$n"; i=2
  while [ -e "$t" ]; do t="$2/($i) $n"; i=$((i + 1)); done
  mv -T -- "$f" "$t" || true # what cannot be moved stays, see settle
done < <(find "$1" -mindepth 1 -maxdepth 1 ! -name bin ! -name lib ! -name uninstall.sh -print0); }
# Finishes what a run that was cut short left in $old: it may be the only copy.
# What could not be moved out of it is kept beside the app under a name that no setup deletes.
settle() { [ -e "$old" ] || return 0; if [ ! -e "$dir" ]; then mv -T -- "$old" "$dir"; return; fi
  keep_others "$old" "$dir"; drop "$old"; [ -e "$old" ] || return 0
  local t="$dir.files" i=2; while [ -e "$t" ]; do t="$dir.files-$i"; i=$((i + 1)); done
  mv -T -- "$old" "$t"; say "옮기지 못한 파일은 여기에 있습니다: $t" "Files that could not be moved are here: $t"; }
running() { local p; for p in /proc/[0-9]*/exe; do case "$(readlink "$p" 2>/dev/null)" in "$dir/bin/Magpie"*|"${before:-$dir}/bin/Magpie"*) return 0;; esac; done; return 1; }

# One at a time: closing the app starts a pending update, which must not meet a setup run by hand.
cache="${XDG_CACHE_HOME:-$HOME/.cache}"; mkdir -p "$cache"
exec 9> "$cache/magpie-setup.lock"
flock -n 9 || die "다른 설치가 진행 중입니다." "Another setup is running."

# The folder of an earlier install elsewhere, which this one replaces.
before="$(readlink "$link" 2>/dev/null || true)"; before="${before%/bin/Magpie}"
if [ -n "$remove" ] || [ -z "$before" ] || ! ours "$before"; then before=; fi
case "$before/" in "$dir/"*) before=;; esac
case "$dir/" in "${before:-?}/"*) before=;; esac

if [ -n "$pid" ]; then for _ in $(seq 300); do kill -0 "$pid" 2>/dev/null || break; sleep 0.2; done; fi
if running; then
  [ -n "$update" ] || die "까치가 켜져 있습니다. 끄고 다시 실행해 주세요." "Magpie is open. Close it and try again."
  for _ in $(seq 50); do running || break; sleep 0.2; done
  running && die "까치가 꺼지지 않았습니다." "Magpie did not close."
fi

if [ -n "$remove" ]; then
  ours "$dir" || die "까치가 설치된 폴더가 아닙니다: $dir" "Not a Magpie folder: $dir"
  drop "$dir"
  rm -f -- "$desktop" "$icon"
  [ "$(readlink "$link" 2>/dev/null)" = "$dir/bin/Magpie" ] && rm -f -- "$link"
  if [ -n "$data" ]; then
    for n in tools cookies work web updates settings.properties settings.properties.part login.log history.json history.json.part instance.json extension; do rm -rf -- "$share/magpie/$n"; done
    rmdir -- "$share/magpie" 2>/dev/null || true
  fi
  say "까치를 지웠습니다. 받은 영상은 그대로 있습니다." "Magpie is removed. Your videos are still there."
  exit 0
fi

# Also after a failed update: the old version is still there and the user expects the app back.
new="$dir.magpie-new"; old="$dir.magpie-old" # names nobody else would give a folder: they get deleted
trap 'code=$?; rm -rf -- "$new"; if [ $code -ne 0 ] && [ -n "$run" ] && ours "$dir"; then start; fi' EXIT

settle
[ "$(uname -m)" = "@ARCH@" ] || die "이 파일은 @ARCH@ 컴퓨터용입니다." "This file is for @ARCH@ computers."
if [ -e "$dir" ] && ! ours "$dir" && [ -n "$(ls -A "$dir")" ]; then
  die "폴더에 다른 파일이 있습니다: $dir" "The folder holds other files: $dir"
fi
say "까치 $VERSION 설치하는 중…" "Installing Magpie $VERSION…"
# Unpacked beside the old copy and swapped, so a failure leaves the old one working.
mkdir -p "$(dirname "$dir")"
rm -rf -- "$new"
mkdir "$new"
start=$(awk '/^__APP__$/ { print NR + 1; exit }' "$self")
tail -n "+$start" "$self" | tar -xz -C "$new"
head -n "$((start - 2))" "$self" > "$new/uninstall.sh"
chmod +x "$new/uninstall.sh" "$new/bin/Magpie"
if [ -e "$dir" ]; then mv -- "$dir" "$old"; fi
if ! mv -- "$new" "$dir"; then [ -e "$old" ] && mv -- "$old" "$dir"; exit 1; fi
settle
[ -z "$before" ] || drop "$before"

mkdir -p "$(dirname "$desktop")" "$(dirname "$icon")" "$(dirname "$link")"
cp -- "$dir/lib/Magpie.png" "$icon"
if [ ! -e "$link" ] || [ -L "$link" ]; then ln -sfn "$dir/bin/Magpie" "$link"; fi
cat > "$desktop" <<END
[Desktop Entry]
Type=Application
Name=Magpie
Name[ko]=까치
Comment=Video downloader for X, YouTube and more
Comment[ko]=X·유튜브 등 영상 받기
Exec="$dir/bin/Magpie"
Icon=magpie
Terminal=false
Categories=AudioVideo;Network;
END
command -v update-desktop-database >/dev/null && update-desktop-database -q "$(dirname "$desktop")" 2>/dev/null || true

missing=$(find "$dir/lib" -name '*.so*' -exec ldd {} + 2>/dev/null | awk '/not found/ && !/libjvm|libjli|libjava|libawt|libverify|libnet|libnio|liblcms|libmlib|libfontmanager|libjawt/ { print $1 }' | sort -u | tr '\n' ' ') || true # ldd fails on files that are not programs
[ -n "$missing" ] && say "주의: 시스템에 없는 라이브러리가 있어 안 켜질 수 있습니다: $missing" "Warning: missing system libraries: $missing"
say "설치했습니다. 앱 목록에서 '까치'를 찾거나 magpie 를 실행하세요." "Installed. Look for Magpie in your apps, or run: magpie"
if [ -n "$run" ]; then start; fi
exit 0
__APP__
