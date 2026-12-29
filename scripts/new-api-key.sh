#!/usr/bin/env sh
# Creates a random API key and prints the config entry that holds only its hash.
# Usage: scripts/new-api-key.sh <name> <scopes>
#   e.g. scripts/new-api-key.sh ops payments:read,payments:write
set -eu
name="${1:?name required}"
scopes="${2:?scopes required, e.g. payments:read}"
key="plk_$(head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 40)"
if command -v sha256sum >/dev/null 2>&1; then sha() { sha256sum; }; else sha() { shasum -a 256; }; fi  # Linux / macOS
hash="$(printf '%s' "$key" | sha | cut -d' ' -f1)"
echo "API key (give it to the client, it is not stored anywhere): $key"
echo "Config entry for API_KEYS:                               $name|$scopes|$hash"
