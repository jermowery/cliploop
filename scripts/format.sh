#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

# shellcheck source=scripts/toolchain-env.sh
source "$ROOT_DIR/scripts/toolchain-env.sh"
ensure_java

echo "==> Formatting Kotlin, Gradle, and config files with Spotless (ktfmt)..."
./gradlew spotlessApply --no-daemon

if [[ -f "$ROOT_DIR/web/package.json" ]]; then
  ensure_bun_and_node
  if ! command -v bun >/dev/null 2>&1; then
    echo "Error: bun is required to format web/ but was not found on PATH." >&2
    exit 1
  fi

  echo "==> Formatting Web PWA sources with Oxfmt..."
  (
    cd "$ROOT_DIR/web"
    if [[ ! -d node_modules ]]; then
      if [[ -f bun.lock || -f bun.lockb ]]; then
        bun install --frozen-lockfile
      else
        bun install
      fi
    fi
    bun run format
  )
fi
