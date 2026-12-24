#!/usr/bin/env bash
# Builds a signed release APK and publishes it to update.lithiaproject.site, following
# docs/self-hosted-updates.md: the APK goes up first under a new version folder, latest.json last.
#
# Usage (Git Bash or any POSIX shell, from the repository root):
#   tools/release/publish-update.sh --notes "Perubahan pertama" --notes "Perubahan kedua"
#   tools/release/publish-update.sh --notes-file notes.txt --required
#   tools/release/publish-update.sh --dry-run --notes "..."      # build + latest.json only, no upload
#
# Server settings come from ~/.lithia-signing/update-server.env (or the environment):
#   LITHIA_UPDATE_SSH=user@host            SSH target of the update server
#   LITHIA_UPDATE_ROOT=/var/www/lithia-updates/public   public DocumentRoot
#   LITHIA_UPDATE_SSH_PORT=22              optional
set -euo pipefail

ORIGIN="https://update.lithiaproject.site"
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CONFIG="${LITHIA_UPDATE_CONFIG:-$HOME/.lithia-signing/update-server.env}"
[ -f "$CONFIG" ] && . "$CONFIG"
ROOT="${LITHIA_UPDATE_ROOT:-/var/www/lithia-updates/public}"
PORT="${LITHIA_UPDATE_SSH_PORT:-22}"

notes=()
required=false
min_version=""
dry_run=false
while [ $# -gt 0 ]; do
    case "$1" in
        --notes) notes+=("$2"); shift 2 ;;
        --notes-file) while IFS= read -r line || [ -n "$line" ]; do
                [ -n "${line// }" ] && notes+=("$line")
            done < "$2"; shift 2 ;;
        --required) required=true; shift ;;
        --min-version) min_version="$2"; shift 2 ;;
        --dry-run) dry_run=true; shift ;;
        -h|--help) sed -n '2,15p' "$0"; exit 0 ;;
        *) echo "Unknown option: $1" >&2; exit 2 ;;
    esac
done
[ ${#notes[@]} -gt 0 ] || { echo "Add at least one --notes line (release notes shown in the app)." >&2; exit 2; }

fail() { echo "ERROR: $*" >&2; exit 1; }

gradle_file="$REPO_ROOT/app/build.gradle.kts"
version_code="$(sed -n 's/^ *versionCode = \([0-9]\+\).*/\1/p' "$gradle_file" | head -1)"
version_name="$(sed -n 's/^ *versionName = "\([^"]\+\)".*/\1/p' "$gradle_file" | head -1)"
[ -n "$version_code" ] && [ -n "$version_name" ] || fail "versionCode/versionName not found in $gradle_file"
min_version="${min_version:-1}"
echo "Release $version_name (versionCode $version_code)"

# A published versionCode is never reused: the app only offers strictly higher versions.
published_code="$(curl -fsS --max-time 20 "$ORIGIN/latest.json" 2>/dev/null \
    | python -I -c 'import json,sys; print(json.load(sys.stdin)["versionCode"])' 2>/dev/null || true)"
if [ -n "$published_code" ] && [ "$version_code" -le "$published_code" ]; then
    fail "server already publishes versionCode $published_code; raise versionCode in app/build.gradle.kts first"
fi

echo "Building release APK…"
(cd "$REPO_ROOT" && ./gradlew --quiet assembleRelease)
apk="$REPO_ROOT/app/build/outputs/apk/release/app-release.apk"
[ -f "$apk" ] || fail "release APK not found; is ~/.lithia-signing/signing.properties present?"

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${LOCALAPPDATA:-}/Android/Sdk}}"
build_tools="$(ls -d "$sdk"/build-tools/* 2>/dev/null | sort -V | tail -1)"
apksigner="$build_tools/apksigner"; [ -f "$apksigner.bat" ] && apksigner="$apksigner.bat"
"$apksigner" verify "$apk" >/dev/null || fail "APK is not signed; check ~/.lithia-signing/signing.properties"
signer="$("$apksigner" verify --print-certs "$apk" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)"
echo "Signer SHA-256: $signer"

sha256="$(sha256sum "$apk" | cut -d' ' -f1)"
size="$(wc -c < "$apk" | tr -d ' ')"
apk_url="$ORIGIN/releases/$version_code/app-release.apk"

out="$REPO_ROOT/app/build/update-release/$version_code"
mkdir -p "$out"
cp "$apk" "$out/app-release.apk"
python -I - "$out/latest.json" "$version_code" "$version_name" "$min_version" "$required" \
    "$apk_url" "$sha256" "$size" "${notes[@]}" <<'PY'
import json, sys
path, code, name, minimum, required, url, sha, size, *notes = sys.argv[1:]
manifest = {
    "versionCode": int(code),
    "versionName": name,
    "minimumVersionCode": int(minimum),
    "required": required == "true",
    "apkUrl": url,
    "sha256": sha,
    "sizeBytes": int(size),
    "releaseNotes": notes,
}
assert 0 < manifest["minimumVersionCode"] <= manifest["versionCode"], "minimumVersionCode out of range"
with open(path, "w", encoding="utf-8") as f:
    json.dump(manifest, f, ensure_ascii=False, indent=2)
    f.write("\n")
PY
echo "Prepared $out (sha256 $sha256, $size bytes)"
cat "$out/latest.json"

if $dry_run; then
    echo "Dry run: nothing uploaded."
    exit 0
fi

[ -n "${LITHIA_UPDATE_SSH:-}" ] || fail "set LITHIA_UPDATE_SSH=user@host in $CONFIG"
ssh_cmd=(ssh -p "$PORT" -o BatchMode=yes "$LITHIA_UPDATE_SSH")
remote_dir="$ROOT/releases/$version_code"

echo "Uploading APK to $LITHIA_UPDATE_SSH:$remote_dir…"
"${ssh_cmd[@]}" "test ! -e '$remote_dir/app-release.apk'" \
    || fail "$remote_dir/app-release.apk already exists on the server; never overwrite a published version"
"${ssh_cmd[@]}" "mkdir -p '$remote_dir'"
scp -P "$PORT" -o BatchMode=yes "$out/app-release.apk" "$LITHIA_UPDATE_SSH:$remote_dir/app-release.apk.tmp"
remote_sha="$("${ssh_cmd[@]}" "sha256sum '$remote_dir/app-release.apk.tmp'" | cut -d' ' -f1)"
[ "$remote_sha" = "$sha256" ] || fail "uploaded APK hash differs ($remote_sha)"
"${ssh_cmd[@]}" "mv '$remote_dir/app-release.apk.tmp' '$remote_dir/app-release.apk' && chmod 644 '$remote_dir/app-release.apk'"

echo "Publishing latest.json…"
scp -P "$PORT" -o BatchMode=yes "$out/latest.json" "$LITHIA_UPDATE_SSH:$ROOT/latest.json.tmp"
"${ssh_cmd[@]}" "chmod 644 '$ROOT/latest.json.tmp' && mv '$ROOT/latest.json.tmp' '$ROOT/latest.json'"

echo "Checking the public files…"
public_sha="$(curl -fsS --max-time 120 "$apk_url" | sha256sum | cut -d' ' -f1)"
[ "$public_sha" = "$sha256" ] || fail "public APK hash differs ($public_sha); check the web server and Cloudflare cache"
public_code="$(curl -fsS --max-time 20 -H 'Cache-Control: no-cache' "$ORIGIN/latest.json" \
    | python -I -c 'import json,sys; print(json.load(sys.stdin)["versionCode"])')"
[ "$public_code" = "$version_code" ] || fail "public latest.json still shows versionCode $public_code"
echo "Published $version_name (versionCode $version_code). Phones get it from Pengaturan → Pembaruan Aplikasi."
