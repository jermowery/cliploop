#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

chmod +x "$ROOT_DIR/scripts/hooks/pre-commit"
git config core.hooksPath scripts/hooks
echo "Installed repository git hooks (core.hooksPath = scripts/hooks)."
