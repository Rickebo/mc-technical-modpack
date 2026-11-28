#!/usr/bin/env bash
set -euo pipefail

if [[ "${BASH_SOURCE[0]}" != "bash" && -f "$(dirname "${BASH_SOURCE[0]}")/install.py" ]]; then
  installer="$(dirname "${BASH_SOURCE[0]}")/install.py"
else
  installer="$(mktemp)"
  trap 'rm -f "$installer"' EXIT
  curl --fail --silent --show-error --location \
    https://raw.githubusercontent.com/Rickebo/mc-technical-modpack/main/scripts/install/install.py \
    --output "$installer"
fi

python3 "$installer"
