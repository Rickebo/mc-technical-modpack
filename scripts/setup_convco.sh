#!/usr/bin/env bash
set -euo pipefail

version=0.7.1
archive="$RUNNER_TEMP/convco-${version}-x86_64-unknown-linux-musl.tar.gz"
url="https://github.com/convco/convco/releases/download/v${version}/convco-x86_64-unknown-linux-musl.tar.gz"
expected_sha256=301c52cf3825cf9bdc66832bc2936c31816e5b468d02f125469ca3b489cbce72

curl --fail --location --silent --show-error "$url" --output "$archive"
echo "$expected_sha256  $archive" | sha256sum --check --status
tar -xzf "$archive" --strip-components=1 -C "$RUNNER_TEMP" \
  "convco-x86_64-unknown-linux-musl/convco"
echo "$RUNNER_TEMP" >> "$GITHUB_PATH"
"$RUNNER_TEMP/convco" --version
