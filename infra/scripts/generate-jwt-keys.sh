#!/usr/bin/env bash
# Creates the Ed25519 key pair that signs access tokens, in infra/secrets/ (git-ignored).
# Run once from anywhere:  infra/scripts/generate-jwt-keys.sh
set -euo pipefail

secrets_dir="$(cd "$(dirname "$0")/.." && pwd)/secrets"
private_key="$secrets_dir/jwt-private.pem"
public_key="$secrets_dir/jwt-public.pem"

if [[ -e "$private_key" ]]; then
  echo "Keys already exist in $secrets_dir. Delete them first to make new ones (signs everyone out)."
  exit 0
fi

mkdir -p "$secrets_dir"
umask 077                                    # only your user can read the private key
openssl genpkey -algorithm ed25519 -out "$private_key"
openssl pkey -in "$private_key" -pubout -out "$public_key"
echo "Created $private_key and $public_key"
