#!/usr/bin/env bash
set -euo pipefail

installer_source="${BASH_SOURCE[0]:-}"
if [[ -n "$installer_source" && -f "$(dirname "$installer_source")/install.py" ]]; then
  installer="$(dirname "$installer_source")/install.py"
else
  installer="$(mktemp)"
  trap 'rm -f "$installer"' EXIT
  curl --fail --silent --show-error --location \
    "${MC_PACK_INSTALLER_URL:-https://raw.githubusercontent.com/Rickebo/mc-technical-modpack/main/scripts/install/install.py}" \
    --output "$installer"
fi

python3 "$installer"
