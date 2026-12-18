#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
module=${1:?Usage: scripts/test-client.sh MODULE [GRADLE_ARGS...]}
case "$module" in
  auto-tool-switch|inventory-tools|mob-utils|audio-utils|technical-config)
    gradle_project="$repo_root/mods/$module"
    ;;
  mob-utils-compat-26.4.1)
    gradle_project="$repo_root/mods/mob-utils/compat/26.4.1"
    ;;
  *) echo "Unknown client test module: $module" >&2; exit 2 ;;
esac
shift

# The null OpenAL backend keeps sound events testable without desktop audio.
exec env -u WAYLAND_DISPLAY SDL_VIDEODRIVER=x11 ALSOFT_DRIVERS=null \
  xvfb-run -a "$gradle_project/gradlew" -p "$gradle_project" \
  runClientGameTest --console=plain "$@"
