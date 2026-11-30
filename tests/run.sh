#!/usr/bin/env bash
# The publishing tests that need no secrets, no network and no JDK.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
bash "$here/test_version.sh"
bash "$here/test_bundle.sh"
bash "$here/test_publish_wait.sh"
bash "$here/test_cli.sh"
echo "publish tests passed"
