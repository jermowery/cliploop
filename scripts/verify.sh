#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

WEB_ARGS=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --e2e)
      WEB_ARGS+=("--e2e")
      shift
      ;;
    -h|--help)
      echo "Usage: ./scripts/verify.sh [--e2e]"
      exit 0
      ;;
    *)
      echo "Error: Unknown argument: $1" >&2
      echo "Usage: ./scripts/verify.sh [--e2e]" >&2
      exit 2
      ;;
  esac
done

if [[ -z "${JAVA_HOME:-}" && -d "$HOME/.local/jdks/temurin-21" ]]; then
  export JAVA_HOME="$HOME/.local/jdks/temurin-21"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

collect_spdx_targets() {
  local dir
  for dir in app/src shared/src; do
    if [[ -d "$dir" ]]; then
      find "$dir" -type f -name "*.kt" -print0
    fi
  done
  for dir in web/src web/e2e; do
    if [[ -d "$dir" ]]; then
      find "$dir" -type f -name "*.ts" ! -name "*.d.ts" -print0
    fi
  done
  if [[ -d scripts ]]; then
    find scripts -type f \( -name "*.sh" -o -name "*.py" -o -path "scripts/hooks/*" \) -print0
  fi
}

echo "==> Checking SPDX license headers..."
MISSING_SPDX=$(
  collect_spdx_targets | xargs -0 -r grep -LE "SPDX-License-Identifier: (GPL-3\.0-or-later|Apache-2\.0)" || true
)
if [[ -n "$MISSING_SPDX" ]]; then
  echo "Error: Missing SPDX-License-Identifier header in:" >&2
  echo "$MISSING_SPDX" >&2
  exit 1
fi

echo "==> Checking for hardcoded user-facing UI strings..."
python3 scripts/check-hardcoded-strings.py

echo "==> Running Spotless (ktfmt), Detekt, :shared JVM tests, Android unit tests, strict lint, and debug APK..."
./gradlew spotlessCheck detekt :shared:detekt :shared:jvmTest testDebugUnitTest lintDebug assembleDebug --no-daemon

echo "==> Building release AAB..."
./gradlew bundleRelease --no-daemon

echo "==> Verifying 16 KB ELF alignment and zero sensitive permissions in release AAB..."
python3 - <<'PY'
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile

aab_path = "app/build/outputs/bundle/release/app-release.aab"
with zipfile.ZipFile(aab_path) as z:
    for name in z.namelist():
        if name.endswith(".so"):
            if not name.endswith("/libandroidx.graphics.path.so"):
                print(f"Unexpected native library in AAB: {name}", file=sys.stderr)
                sys.exit(1)
            data = z.read(name)
            if data[:4] == b"\x7fELF" and data[4] == 2:
                e_phoff = struct.unpack_from("<Q", data, 32)[0]
                e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
                for i in range(e_phnum):
                    off = e_phoff + i * e_phentsize
                    if struct.unpack_from("<I", data, off)[0] == 1:
                        p_align = struct.unpack_from("<Q", data, off + 48)[0]
                        if p_align < 0x4000:
                            print(f"{name} PT_LOAD p_align {hex(p_align)} < 16 KB", file=sys.stderr)
                            sys.exit(1)

manifest_path = "app/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml"
root = ET.parse(manifest_path).getroot()
ns = "{http://schemas.android.com/apk/res/android}"
perms = [el.attrib.get(f"{ns}name", "") for el in root.findall("uses-permission")]
for p in perms:
    for forbidden in ["android.permission.INTERNET", "READ_MEDIA_VIDEO", "WRITE_EXTERNAL_STORAGE"]:
        if forbidden in p:
            print(f"Forbidden permission in merged manifest: {p}", file=sys.stderr)
            sys.exit(1)

print(f"All Android checks passed! AAB={aab_path}, manifest uses-permissions={perms}")
PY

echo "==> Running Web verification..."
"$ROOT_DIR/scripts/verify-web.sh" "${WEB_ARGS[@]}"
