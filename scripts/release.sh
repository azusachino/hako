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
  local sdk_dir candidate
  for sdk_dir in \
    "${ANDROID_HOME:-}" \
    "${ANDROID_SDK_ROOT:-}" \
    "/opt/homebrew/share/android-commandlinetools" \
    "$HOME/Library/Android/sdk" \
    "$HOME/Android/Sdk"; do
    [[ -n "$sdk_dir" && -d "$sdk_dir/build-tools" ]] || continue
    candidate="$(find "$sdk_dir/build-tools" -maxdepth 2 -name apksigner -type f 2>/dev/null | sort -V | tail -n 1 || true)"
    if [[ -n "$candidate" && -x "$candidate" ]]; then
      echo "$candidate"
      return 0
    fi
  done
  return 1
}

apksigner_bin="$(find_apksigner || true)"
if [[ -z "$apksigner_bin" ]]; then
  echo "apksigner not found on PATH or in Android SDK build-tools" >&2
  exit 1
fi

echo "APK: $apk"
"$apksigner_bin" verify --verbose "$apk"
