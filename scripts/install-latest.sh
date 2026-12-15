#!/usr/bin/env bash
# Installs the newest KuroMix build from GitHub Actions on a phone connected over adb
# (USB or wireless), without going through Telegram.
#
#   scripts/install-latest.sh            newest successful master build (release APK)
#   scripts/install-latest.sh 12345678   that run instead (the number in the run's URL)
#   scripts/install-latest.sh --debug    the debug APK of the newest build
#
# Needs the GitHub CLI (gh, logged in) and adb. The phone may ask you to confirm the install.
set -euo pipefail

REPO="VxnillaIce/KuroMix"
ARTIFACT="app-release-apk"
RUN_ID=""
for arg in "$@"; do
  case "$arg" in
    --debug) ARTIFACT="app-debug-apk" ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) RUN_ID="$arg" ;;
  esac
done

ADB=$(command -v adb || true)
if [[ -z "$ADB" ]]; then
  for sdk in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "${LOCALAPPDATA:-}/Android/Sdk" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    [[ -n "$sdk" ]] || continue
    for exe in "$sdk/platform-tools/adb" "$sdk/platform-tools/adb.exe"; do
      [[ -x "$exe" ]] && { ADB="$exe"; break 2; }
    done
  done
fi
[[ -n "$ADB" ]] || { echo "adb not found. Install Android platform-tools or put adb on PATH." >&2; exit 1; }
command -v gh >/dev/null || { echo "gh (GitHub CLI) not found: https://cli.github.com" >&2; exit 1; }

"$ADB" get-state >/dev/null 2>&1 || { echo "No phone found by adb. Plug it in (or connect wireless debugging) and allow this computer." >&2; exit 1; }

if [[ -z "$RUN_ID" ]]; then
  RUN_ID=$(gh run list -R "$REPO" --workflow build.yml --branch master --status success --limit 1 \
    --json databaseId -q '.[0].databaseId')
  [[ -n "$RUN_ID" ]] || { echo "No successful master build found." >&2; exit 1; }
fi
TITLE=$(gh run view "$RUN_ID" -R "$REPO" --json displayTitle,number -q '"#\(.number) \(.displayTitle)"')
echo "Build $TITLE"

DIR=$(mktemp -d)
trap 'rm -rf "$DIR"' EXIT
gh run download "$RUN_ID" -R "$REPO" -n "$ARTIFACT" -D "$DIR"
APK=$(find "$DIR" -name '*.apk' | head -n1)
[[ -n "$APK" ]] || { echo "That build has no $ARTIFACT (artifacts expire after 90 days)." >&2; exit 1; }
echo "Installing $(basename "$APK")…"

# Git Bash on Windows would rewrite the temp path for adb; pass a Windows path there.
INSTALL_PATH="$APK"
command -v cygpath >/dev/null && INSTALL_PATH=$(cygpath -w "$APK")

if OUT=$("$ADB" install -r "$INSTALL_PATH" 2>&1); then
  echo "$OUT" | tail -n1
  echo "Done. If the rear card hook changed, restart the rear screen app (or reboot) to load it."
else
  echo "$OUT" | tail -n2 >&2
  case "$OUT" in
    *UPDATE_INCOMPATIBLE*|*signatures*)
      echo "The installed KuroMix is signed with another key (a local build?). Uninstall it first" >&2
      echo "(you'll need to redo notification access and accessibility), then run this again." >&2 ;;
    *VERSION_DOWNGRADE*)
      echo "The phone has a newer versionCode than this build." >&2 ;;
    *USER_RESTRICTED*)
      echo "The install was cancelled on the phone. Run again and confirm it there." >&2 ;;
  esac
  exit 1
fi
