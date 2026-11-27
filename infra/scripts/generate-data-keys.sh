#!/usr/bin/env bash
# Creates the two field-encryption keys (ADR-015) in infra/secrets/ (git-ignored):
#   data-key         AES-256 key that encrypts consumer numbers
#   blind-index-key  HMAC key that makes searchable fingerprints of them
# Run once from anywhere:  infra/scripts/generate-data-keys.sh
set -euo pipefail

secrets_dir="$(cd "$(dirname "$0")/.." && pwd)/secrets"
mkdir -p "$secrets_dir"
umask 077                                    # only your user can read the keys

for name in data-key blind-index-key; do
  file="$secrets_dir/$name"
  if [[ -e "$file" ]]; then
    echo "$file already exists; keeping it (replacing it makes stored data unreadable)."
  else
    openssl rand -base64 32 > "$file"
    echo "Created $file"
  fi
done
