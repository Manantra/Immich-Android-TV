#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
archive="${1:-$HOME/Downloads/Mimmich-Android-Branding.zip}"
expected=aec4b990a2c5ce302dbb3a83cd7cff52d4722ffee5113ad7a6cae61d3ecccae9
if [[ ! -f "$archive" ]]; then echo "Missing branding archive: $archive" >&2; exit 1; fi
actual=$(shasum -a 256 "$archive" | awk '{print $1}')
[[ "$actual" == "$expected" ]] || { echo 'Archive checksum mismatch' >&2; exit 1; }
unzip -o "$archive" -d .
shasum -a 256 -c branding/mimmich/SHA256SUMS.txt
