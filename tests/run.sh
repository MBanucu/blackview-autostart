#!/usr/bin/env bash
# The publishing tests that need no secrets, no network and no JDK.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
bash "$here/test_version.sh"
bash "$here/test_bundle.sh"
bash "$here/test_publish_wait.sh"
bash "$here/test_cli.sh"
# The device suite's parser is the device-free half of tests/device.sh: no
# adb, no Android, just the two facts the recorded snapshots must carry.
python3 "$here/test_report.py"
echo "publish tests passed"
