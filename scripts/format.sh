#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [[ -z "${JAVA_HOME:-}" && -d "$HOME/.local/jdks/temurin-21" ]]; then
  export JAVA_HOME="$HOME/.local/jdks/temurin-21"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

echo "==> Formatting Kotlin, Gradle, and config files with Spotless (ktfmt)..."
./gradlew spotlessApply --no-daemon

if [[ -f "$ROOT_DIR/web/package.json" ]]; then
  if ! command -v bun >/dev/null 2>&1; then
    for bin_dir in "$HOME/.bun/bin" "$HOME/.nvm/versions/node/v26.11.1/bin"; do
      if [[ -d "$bin_dir" && ":$PATH:" != *":$bin_dir:"* ]]; then
        export PATH="$bin_dir:$PATH"
      fi
    done
  fi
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
