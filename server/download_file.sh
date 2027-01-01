#!/usr/bin/env bash
set -e

path=$1
url=$2
expected_sha256_hash=$3

echo "Downloading $path.tmp..."
curl --fail --show-error --silent --location --output "$path.tmp" "$url"

actual_hash="$(sha256sum "$path.tmp" | cut -f 1 -d ' ')"
if [ "$actual_hash" != "$expected_sha256_hash" ]; then
  echo "ERROR: hashes for $path.tmp do not match! expected: $expected_sha256_hash, but got $actual_hash"
  rm "$path.tmp"
  exit 1
fi

mv "$path.tmp" "$path"

