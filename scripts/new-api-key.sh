#!/usr/bin/env sh
# Creates a random API key and prints the config entry that holds only its hash.
# Usage: scripts/new-api-key.sh <name> <scopes>
#   e.g. scripts/new-api-key.sh ops payments:read,payments:write
set -eu
name="${1:?name required}"
scopes="${2:?scopes required, e.g. payments:read}"
key="plk_$(head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 40)"
hash="$(printf '%s' "$key" | sha256sum | cut -d' ' -f1)"
echo "API key (give it to the client, it is not stored anywhere): $key"
echo "Config entry for API_KEYS:                               $name|$scopes|$hash"
