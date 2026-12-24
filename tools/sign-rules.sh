#!/bin/sh
# Tests and signs core/assets/Rules.json. Bump "version" in it first.
set -e
cd "$(dirname "$0")/.."
tools/check.sh || { echo "Tests fail. Not signed."; exit 1; }
/opt/homebrew/opt/openssl@3/bin/openssl pkeyutl -sign -rawin -inkey "$HOME/.sanscroll/rules-ed25519.pem" \
  -in core/assets/Rules.json -out core/assets/Rules.json.sig
echo "Signed version $(python3 -Ic 'import json;print(json.load(open("core/assets/Rules.json"))["version"])')"
