#!/usr/bin/env bash
# Builds a signed release APK and publishes it through the POS legacy update API
# (https://api-ijm.lithiaproject.site/api/app-updates), following docs/self-hosted-updates.md.
#
# Usage (Git Bash, from the repository root):
#   tools/release/publish-update.sh --notes "Perubahan pertama" --notes "Perubahan kedua"
#   tools/release/publish-update.sh --notes-file notes.txt --required --min-version 2
#   tools/release/publish-update.sh --dry-run --notes "..."     # build and check only, no upload
#
# Upload needs a POS admin account. Give it through POS_ADMIN_USERNAME / POS_ADMIN_PASSWORD, or the
# script asks for it (password hidden). The password and token are never written to disk, printed,
# or passed on a command line.
set -euo pipefail

API="https://api-ijm.lithiaproject.site"
UPDATE_API="$API/api/app-updates"
PACKAGE="com.niimbot.printagent"
MAX_APK_BYTES=$((95 * 1024 * 1024))
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="$REPO_ROOT/app/build/update-release"

notes=()
required=false
min_version=""
dry_run=false
while [ $# -gt 0 ]; do
    case "$1" in
        --notes) notes+=("$2"); shift 2 ;;
        --notes-file) while IFS= read -r line || [ -n "$line" ]; do
                line="${line%$'\r'}"
                [ -n "${line// }" ] && notes+=("$line")
            done < "$2"; shift 2 ;;
        --required) required=true; shift ;;
        --min-version) min_version="$2"; shift 2 ;;
        --dry-run) dry_run=true; shift ;;
        -h|--help) sed -n '2,12p' "$0"; exit 0 ;;
        *) echo "Unknown option: $1" >&2; exit 2 ;;
    esac
done
[ ${#notes[@]} -gt 0 ] || { echo "Add at least one --notes line (release notes shown in the app)." >&2; exit 2; }

fail() { echo "ERROR: $*" >&2; exit 1; }

py=""
for candidate in python3 python; do
    if command -v "$candidate" >/dev/null && "$candidate" -c "pass" 2>/dev/null; then py="$candidate"; break; fi
done
[ -n "$py" ] || fail "Python 3 is required"
json_field() { "$py" -I -c 'import json,sys; print(json.load(sys.stdin)[sys.argv[1]])' "$1"; }

gradle_file="$REPO_ROOT/app/build.gradle.kts"
version_code="$(sed -n 's/^ *versionCode = \([0-9]\+\).*/\1/p' "$gradle_file" | head -1)"
version_name="$(sed -n 's/^ *versionName = "\([^"]\+\)".*/\1/p' "$gradle_file" | head -1)"
[ -n "$version_code" ] && [ -n "$version_name" ] || fail "versionCode/versionName not found in $gradle_file"
if [ -n "$min_version" ] && { [ "$min_version" -lt 1 ] || [ "$min_version" -gt "$version_code" ]; }; then
    fail "--min-version must be between 1 and $version_code"
fi
mkdir -p "$WORK"
# Keep a copy of the output for troubleshooting; it never contains the password or token.
exec > >(tee "$WORK/publish.log") 2>&1
trap 'sleep 0.5' EXIT # let tee print the last lines before the window prompts again
echo "Release $version_name (versionCode $version_code), $(date '+%Y-%m-%d %H:%M:%S')"

# The server only accepts a strictly higher versionCode; check first to avoid a wasted build.
status="$(curl -sS --max-time 20 -o "$WORK/latest-check.json" -w '%{http_code}' "$UPDATE_API/latest.json" || true)"
case "$status" in
    200) published_code="$(json_field versionCode < "$WORK/latest-check.json")"
         echo "Server publishes versionCode $published_code"
         [ "$version_code" -gt "$published_code" ] \
             || fail "raise versionCode in app/build.gradle.kts above $published_code first" ;;
    404) echo "Server has no release yet: this first release locks the package and signing certificate." ;;
    *) fail "cannot read $UPDATE_API/latest.json (HTTP $status)" ;;
esac
rm -f "$WORK/latest-check.json"

echo "Building release APK…"
(cd "$REPO_ROOT" && ./gradlew --quiet assembleRelease)
apk_dir="$REPO_ROOT/app/build/outputs/apk/release"
apk="$apk_dir/app-release.apk"
[ -f "$apk" ] || fail "release APK not found; is ~/.lithia-signing/signing.properties present?"

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${LOCALAPPDATA:-}/Android/Sdk}}"
build_tools="$(ls -d "$sdk"/build-tools/* 2>/dev/null | sort -V | tail -1)"
[ -n "$build_tools" ] || fail "Android build-tools not found under $sdk"
tool() {
    if [ -f "$build_tools/$1.bat" ]; then echo "$build_tools/$1.bat"
    elif [ -f "$build_tools/$1.exe" ]; then echo "$build_tools/$1.exe"
    else echo "$build_tools/$1"; fi
}
"$(tool apksigner)" verify "$apk" >/dev/null || fail "APK is not signed; check ~/.lithia-signing/signing.properties"
signer="$("$(tool apksigner)" verify --print-certs "$apk" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)"
badging="$("$(tool aapt2)" dump badging "$apk" | head -1)"
apk_package="$(sed -n "s/.*package: name='\([^']*\)'.*/\1/p" <<<"$badging")"
apk_code="$(sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" <<<"$badging")"
[ "$apk_package" = "$PACKAGE" ] || fail "APK package is '$apk_package', expected $PACKAGE"
[ "$apk_code" = "$version_code" ] || fail "APK versionCode is '$apk_code', expected $version_code"
sha256="$(sha256sum "$apk" | cut -d' ' -f1)"
size="$(wc -c < "$apk" | tr -d ' ')"
[ "$size" -le "$MAX_APK_BYTES" ] || fail "APK is $size bytes; the server accepts at most 95 MiB"
release_notes="$(printf '%s\n' "${notes[@]}")"

echo "Package:        $apk_package"
echo "Signer SHA-256: $signer"
echo "APK SHA-256:    $sha256 ($size bytes)"
echo "Required:       $required, minimumVersionCode: ${min_version:-server default}"
echo "Release notes:"; printf '  - %s\n' "${notes[@]}"

if $dry_run; then
    echo "Dry run: nothing uploaded."
    exit 0
fi

username="${POS_ADMIN_USERNAME:-}"
password="${POS_ADMIN_PASSWORD:-}"
if [ -z "$username" ] || [ -z "$password" ]; then
    [ -t 0 ] || fail "set POS_ADMIN_USERNAME and POS_ADMIN_PASSWORD, or run in a terminal to be asked"
    [ -n "$username" ] || read -r -p "Username admin POS: " username
    [ -n "$password" ] || { read -r -s -p "Password admin POS: " password; echo; }
fi

echo "Logging in to POS as admin…"
login_body="$(USERNAME="$username" PASSWORD="$password" "$py" -I -c \
    'import json,os; print(json.dumps({"username": os.environ["USERNAME"], "password": os.environ["PASSWORD"]}))')"
unset password POS_ADMIN_PASSWORD
login_response="$(printf '%s' "$login_body" | curl -sS --max-time 30 -X POST "$API/api/auth/login" \
    -H "Content-Type: application/json" --data-binary @- -w '\n%{http_code}')" || true
unset login_body
login_status="${login_response##*$'\n'}"
[ "$login_status" = "200" ] || fail "login failed (HTTP $login_status)"
token="$(printf '%s' "${login_response%$'\n'*}" | json_field access_token)"
unset login_response
[ -n "$token" ] || fail "login response has no access_token"

form=(-F "file=@app-release.apk;type=application/vnd.android.package-archive"
      --form-string "releaseNotes=$release_notes"
      --form-string "required=$required")
[ -n "$min_version" ] && form+=(--form-string "minimumVersionCode=$min_version")
# True when the server already publishes exactly this APK (an upload can succeed and lose its answer).
already_published() {
    local manifest
    manifest="$(curl -fsS --max-time 20 -H 'Cache-Control: no-cache' "$UPDATE_API/latest.json" 2>/dev/null)" || return 1
    [ "$(json_field versionCode <<<"$manifest")" = "$version_code" ] \
        && [ "$(json_field sha256 <<<"$manifest" | tr 'A-F' 'a-f')" = "$sha256" ] || return 1
    upload_response="$manifest"$'\n201'
}
# A dropped connection (HTTP 000, or 100 when it broke mid-upload) or a gateway error is retried. That is safe: the server refuses a
# versionCode it already has, so the same release can never be stored twice.
max_attempts=5
for ((attempt = 1; attempt <= max_attempts; attempt++)); do
    echo "Uploading APK (attempt $attempt of $max_attempts, can take a few minutes)…"
    # The token reaches curl through stdin (--config -), so it never shows up in the process list.
    upload_response="$(cd "$apk_dir" && printf 'header = "Authorization: Bearer %s"\n' "$token" \
        | curl -sS --connect-timeout 30 --max-time 900 --config - -X POST "$UPDATE_API/releases" "${form[@]}" \
            -w '\n%{http_code}')" || true
    case "${upload_response##*$'\n'}" in
        000|100|409|502|503|504|52?) ;;
        *) break ;;
    esac
    if already_published; then echo "The server already has this APK."; break; fi
    [ "${upload_response##*$'\n'}" != "409" ] || break
    if [ "$attempt" -lt "$max_attempts" ]; then
        echo "Upload interrupted (HTTP ${upload_response##*$'\n'}); trying again in $((attempt * 5)) seconds."
        sleep $((attempt * 5))
    fi
done
unset token
upload_status="${upload_response##*$'\n'}"
upload_body="${upload_response%$'\n'*}"
case "$upload_status" in
    201) ;;
    401|403) fail "upload refused (HTTP $upload_status): log in with a POS admin account. $upload_body" ;;
    409) fail "upload refused (HTTP 409): $upload_body" ;;
    413) fail "upload refused (HTTP 413): APK is larger than 95 MiB" ;;
    422) fail "upload refused (HTTP 422): $upload_body" ;;
    000|100) fail "connection dropped on every attempt; try another network (for example a phone hotspot)" ;;
    *) fail "upload failed (HTTP $upload_status): $upload_body" ;;
esac
echo "Published:"
printf '%s\n' "$upload_body" | "$py" -I -m json.tool

echo "Checking the public files…"
curl -fsS --max-time 20 -H 'Cache-Control: no-cache' -o "$WORK/latest.json" "$UPDATE_API/latest.json"
public_code="$(json_field versionCode < "$WORK/latest.json")"
public_sha="$(json_field sha256 < "$WORK/latest.json")"
public_size="$(json_field sizeBytes < "$WORK/latest.json")"
apk_url="$(json_field apkUrl < "$WORK/latest.json")"
[ "$public_code" = "$version_code" ] || fail "public latest.json shows versionCode $public_code"
[ "${public_sha,,}" = "$sha256" ] || fail "latest.json sha256 $public_sha differs from the built APK"
[ "$public_size" = "$size" ] || fail "latest.json sizeBytes $public_size differs from the built APK ($size)"
[ "$apk_url" = "$UPDATE_API/releases/$version_code/app-release.apk" ] || fail "unexpected apkUrl $apk_url"
curl -fsS --max-time 900 -o "$WORK/downloaded.apk" "$apk_url"
downloaded_sha="$(sha256sum "$WORK/downloaded.apk" | cut -d' ' -f1)"
downloaded_size="$(wc -c < "$WORK/downloaded.apk" | tr -d ' ')"
rm -f "$WORK/downloaded.apk"
[ "$downloaded_sha" = "$sha256" ] || fail "downloaded APK hash $downloaded_sha differs"
[ "$downloaded_size" = "$size" ] || fail "downloaded APK is $downloaded_size bytes, expected $size"
echo "OK: $apk_url ($size bytes, sha256 $sha256)"
echo "Phones get it from Pengaturan → Pembaruan Aplikasi → Periksa Pembaruan."
