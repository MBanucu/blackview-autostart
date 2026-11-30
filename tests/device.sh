#!/usr/bin/env bash
# The phone half of the autostart suite. See tests/device.py --help.
#
#   bash tests/device.sh --check         # 0 with a phone, 3 without
#   bash tests/device.sh                 # record one off/on toggle
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
exec python3 "$here/device.py" "$@"
