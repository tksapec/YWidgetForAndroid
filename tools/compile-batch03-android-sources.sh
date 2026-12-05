#!/usr/bin/env bash
set -euo pipefail

# Keep the established verification entry point while using the Batch 04
# version-pinned cached artifact manifest.
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec "$script_dir/compile-batch04-android-sources.sh" "$@"
