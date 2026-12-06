#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

WEB_ARGS=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --e2e|--skip-wasm-browser-test)
      WEB_ARGS+=("$1")
      shift
      ;;
    -h|--help)
      echo "Usage: ./scripts/verify.sh [--e2e] [--skip-wasm-browser-test]"
      exit 0
      ;;
    *)
      echo "Error: Unknown argument: $1" >&2
      echo "Usage: ./scripts/verify.sh [--e2e] [--skip-wasm-browser-test]" >&2
      exit 2
      ;;
  esac
done

# shellcheck source=scripts/toolchain-env.sh
source "$ROOT_DIR/scripts/toolchain-env.sh"
ensure_java

echo "==> Checking SPDX license headers..."
python3 "$ROOT_DIR/scripts/check-spdx-headers.py"

echo "==> Checking for hardcoded user-facing UI strings..."
python3 "$ROOT_DIR/scripts/check-hardcoded-strings.py"

echo "==> Running Spotless (ktfmt), Detekt, :shared JVM tests, Android unit tests, strict lint, and debug APK..."
./gradlew spotlessCheck detekt :shared:jvmTest testDebugUnitTest lintDebug assembleDebug --no-daemon

echo "==> Building release AAB..."
./gradlew bundleRelease --no-daemon

echo "==> Verifying 16 KB ELF alignment and Play Store compliance in release AAB..."
python3 "$ROOT_DIR/scripts/check-aab-compliance.py"

echo "==> Running Web verification..."
"$ROOT_DIR/scripts/verify-web.sh" "${WEB_ARGS[@]}"
