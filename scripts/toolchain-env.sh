#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Shared toolchain lookup helpers sourced by repo scripts and git hooks.

ensure_java() {
  if [[ -z "${JAVA_HOME:-}" && -d "$HOME/.local/jdks/temurin-21" ]]; then
    export JAVA_HOME="$HOME/.local/jdks/temurin-21"
    if [[ ":$PATH:" != *":$JAVA_HOME/bin:"* ]]; then
      export PATH="$JAVA_HOME/bin:$PATH"
    fi
  fi
}

ensure_bun_and_node() {
  if ! command -v bun >/dev/null 2>&1 && [[ -d "$HOME/.bun/bin" && ":$PATH:" != *":$HOME/.bun/bin:"* ]]; then
    export PATH="$HOME/.bun/bin:$PATH"
  fi

  if ! command -v node >/dev/null 2>&1 || ! command -v bun >/dev/null 2>&1; then
    local nvm_base="${NVM_DIR:-$HOME/.nvm}"
    local latest_nvm_bin=""
    if [[ -d "$nvm_base/versions/node" ]]; then
      local bin_dir ver
      latest_nvm_bin="$(
        for bin_dir in "$nvm_base"/versions/node/*/bin; do
          [[ -d "$bin_dir" ]] || continue
          ver="${bin_dir%/bin}"
          ver="${ver##*/}"
          ver="${ver#v}"
          printf '%s\t%s\n' "$ver" "$bin_dir"
        done | sort -t. -k1,1n -k2,2n -k3,3n | tail -n 1 | cut -f2- || true
      )"
    fi
    if [[ -n "$latest_nvm_bin" && ":$PATH:" != *":$latest_nvm_bin:"* ]]; then
      if command -v node >/dev/null 2>&1; then
        export PATH="$PATH:$latest_nvm_bin"
      else
        export PATH="$latest_nvm_bin:$PATH"
      fi
    fi
  fi
}
