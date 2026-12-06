#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

RUN_E2E=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --e2e)
      RUN_E2E=true
      shift
      ;;
    -h|--help)
      echo "Usage: ./scripts/verify-web.sh [--e2e]"
      exit 0
      ;;
    *)
      echo "Error: Unknown argument: $1" >&2
      echo "Usage: ./scripts/verify-web.sh [--e2e]" >&2
      exit 2
      ;;
  esac
done

if [[ -z "${JAVA_HOME:-}" && -d "$HOME/.local/jdks/temurin-21" ]]; then
  export JAVA_HOME="$HOME/.local/jdks/temurin-21"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

if ! command -v bun >/dev/null 2>&1; then
  for bin_dir in "$HOME/.bun/bin" "$HOME/.nvm/versions/node/v26.11.1/bin"; do
    if [[ -d "$bin_dir" && ":$PATH:" != *":$bin_dir:"* ]]; then
      export PATH="$bin_dir:$PATH"
    fi
  done
fi

if ! command -v bun >/dev/null 2>&1; then
  echo "Error: bun was not found on PATH (checked ~/.bun/bin and ~/.nvm/versions/node/v26.11.1/bin)." >&2
  exit 1
fi

if [[ ! -f "$ROOT_DIR/web/package.json" ]]; then
  echo "Error: web/package.json not found." >&2
  exit 1
fi

if [[ ! -d "$ROOT_DIR/web/node_modules" ]]; then
  echo "==> Installing web dependencies with Bun..."
  (
    cd "$ROOT_DIR/web"
    if [[ -f bun.lock || -f bun.lockb ]]; then
      bun install --frozen-lockfile
    else
      bun install
    fi
  )
fi

resolve_chrome_bin() {
  if [[ -n "${CHROME_BIN:-}" && -x "${CHROME_BIN}" ]]; then
    return 0
  fi
  local pw_chrome
  pw_chrome="$(cd "$ROOT_DIR/web" && bun -e "import { chromium } from '@playwright/test'; console.log(chromium.executablePath())" 2>/dev/null || true)"
  if [[ -n "$pw_chrome" && -x "$pw_chrome" ]]; then
    export CHROME_BIN="$pw_chrome"
    return 0
  fi
  local candidate
  for candidate in google-chrome chromium chromium-browser; do
    if command -v "$candidate" >/dev/null 2>&1; then
      CHROME_BIN="$(command -v "$candidate")"
      export CHROME_BIN
      return 0
    fi
  done
  return 1
}

if resolve_chrome_bin; then
  echo "==> Running :shared:wasmJsBrowserTest (CHROME_BIN=$CHROME_BIN) and building Kotlin/Wasm production library..."
  ./gradlew :shared:wasmJsBrowserTest :shared:wasmJsBrowserProductionLibraryDistribution --no-daemon
else
  if [[ "$RUN_E2E" == true ]]; then
    echo "Error: No Chrome/Playwright Chromium binary found for :shared:wasmJsBrowserTest / E2E." >&2
    exit 1
  fi
  echo "==> Skipping :shared:wasmJsBrowserTest (no CHROME_BIN / Chromium found); building Kotlin/Wasm production library..."
  ./gradlew :shared:wasmJsBrowserProductionLibraryDistribution --no-daemon
fi

cd "$ROOT_DIR/web"

echo "==> Checking web formatting (Oxfmt)..."
bun run format:check

echo "==> Linting web sources and styles (Oxlint + Stylelint)..."
bun run lint

echo "==> Typechecking web sources (tsc)..."
bun run typecheck

echo "==> Running web unit tests (Bun)..."
bun test

echo "==> Building Web PWA production bundle..."
bun run build

if [[ "$RUN_E2E" == true ]]; then
  echo "==> Running Playwright E2E tests..."
  bun run test:e2e
fi

echo "==> Web verification passed!"
