#!/usr/bin/env bash
set -euo pipefail

./gradlew --no-daemon :app:verifyReleaseSigningConfig :app:assembleRelease "$@"

apk="app/build/outputs/apk/release/app-release.apk"
if [[ ! -f "$apk" ]]; then
  echo "Expected signed release APK not found at $apk" >&2
  exit 1
fi

find_apksigner() {
  if command -v apksigner >/dev/null 2>&1; then
    command -v apksigner
    return 0
  fi

  local sdk_dir="${ANDROID_HOME:-}"
  if [[ -z "$sdk_dir" && -f "local.properties" ]]; then
    sdk_dir="$(
      awk '/^[[:space:]]*sdk\.dir[[:space:]]*=/{sub(/^[^=]*=/, ""); gsub(/^[[:space:]]+|[[:space:]]+$/, ""); gsub(/\\:/, ":"); gsub(/\\\\/, "\\"); print; exit}' local.properties
    )"
  fi

  if [[ -z "$sdk_dir" ]]; then
    echo "Android SDK not found: set ANDROID_HOME or sdk.dir in local.properties" >&2
    return 1
  fi

  local candidate=""
  if [[ -d "$sdk_dir/build-tools" ]]; then
    candidate="$(find "$sdk_dir/build-tools" -maxdepth 2 -name apksigner -type f 2>/dev/null | sort -V | tail -n 1 || true)"
  fi

  if [[ -z "$candidate" || ! -x "$candidate" ]]; then
    echo "apksigner not found in Android SDK build-tools (checked ANDROID_HOME / sdk.dir in local.properties)" >&2
    return 1
  fi

  echo "$candidate"
}

apksigner_bin="$(find_apksigner)"
echo "APK: $apk"
"$apksigner_bin" verify --verbose "$apk"
