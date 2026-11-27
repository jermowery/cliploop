#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

KEYSTORE_FILE="${1:-cliploop-upload.jks}"
KEY_ALIAS="${2:-cliploop}"

if ! command -v keytool >/dev/null 2>&1; then
  echo "Error: keytool not found. Add your JDK bin/ directory to PATH." >&2
  exit 1
fi

if [[ -e "$KEYSTORE_FILE" ]]; then
  echo "Error: $KEYSTORE_FILE already exists. Remove it or pass a different filename." >&2
  exit 1
fi

echo "Generating 4096-bit RSA upload keystore at: $KEYSTORE_FILE (alias: $KEY_ALIAS)"
keytool -genkeypair -v \
  -keystore "$KEYSTORE_FILE" \
  -alias "$KEY_ALIAS" \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000

echo ""
echo "Done! Next, upload your signing secrets to GitHub Actions (keep $KEYSTORE_FILE backed up safely offline and NEVER commit it):"
echo "  base64 -w0 \"$KEYSTORE_FILE\" | gh secret set KEYSTORE_BASE64 -R jermowery/cliploop"
echo "  gh secret set KEY_ALIAS -b\"$KEY_ALIAS\" -R jermowery/cliploop"
echo "  gh secret set KEYSTORE_PASSWORD -R jermowery/cliploop"
echo "  gh secret set KEY_PASSWORD -R jermowery/cliploop"
