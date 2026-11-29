#!/usr/bin/env bash
# `publish.sh --publish` without the portal: a stub `curl` answers the
# deployments list and records the POST. A release-triggered run uploads and
# releases in one job, so the deployment is still VALIDATING when --publish
# starts; posting then returned 400 on 0.1.1 (run 46301606645).
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
work=$(mktemp -d "${TMPDIR:-/tmp}/blackview-autostart-publish.XXXXXX")
trap 'rm -rf "$work"' EXIT

mkdir -p "$work/bin"
cat >"$work/bin/curl" <<'STUB'
#!/usr/bin/env bash
# The script only reads the deployments list (GET) and posts the release (POST).
case " $* " in
    *" -X POST "*)
        echo post >>"$STUB_DIR/calls"
        exit 0
        ;;
esac
n=$(( $(cat "$STUB_DIR/n" 2>/dev/null || echo 0) + 1 ))
printf '%s\n' "$n" >"$STUB_DIR/n"
state=$(sed -n "${n}p" "$STUB_DIR/states")
[ -n "$state" ] || state=$(tail -n 1 "$STUB_DIR/states")
printf '[{"deploymentId":"%s","deploymentName":"blackview-autostart-1.0.0","deploymentState":"%s"}]\n' \
    "$STUB_DEPLOYMENT" "$state"
STUB
chmod +x "$work/bin/curl"

export PATH="$work/bin:$PATH"
export STUB_DIR="$work"
export STUB_DEPLOYMENT="00000000-0000-0000-0000-000000000001"
export CENTRAL_USERNAME=test CENTRAL_PASSWORD=test
export VALIDATE_INTERVAL=0

run_case() { # name, expected-status, states..., [expect-post]
    local name=$1 expected=$2 expect_post=$3
    shift 3
    rm -f "$work/n" "$work/calls"
    printf '%s\n' "$@" >"$work/states"
    set +e
    VALIDATE_TIMEOUT=${VALIDATE_TIMEOUT:-10} \
        bash "$root/publish.sh" --publish "$STUB_DEPLOYMENT" \
        >"$work/$name.out" 2>&1
    local status=$?
    set -e
    if [ "$status" -ne "$expected" ]; then
        echo "FAIL $name: exit $status, expected $expected" >&2
        cat "$work/$name.out" >&2
        exit 1
    fi
    local posted=no
    [ -s "$work/calls" ] && posted=yes
    if [ "$posted" != "$expect_post" ]; then
        echo "FAIL $name: POST=$posted, expected $expect_post" >&2
        cat "$work/$name.out" >&2
        exit 1
    fi
    echo "ok   $name (exit $status, POST=$posted)"
}

# The real shape: the upload is still validating when the release job starts.
run_case validating-then-published 0 yes VALIDATING VALIDATING VALIDATED
# A deployment that is already out is not posted a second time.
run_case already-published 0 no PUBLISHED
# A failed validation must not be released, and must say so.
run_case failed-validation 1 no FAILED
# A portal that never validates ends with the status hint, not a 400.
VALIDATE_TIMEOUT=0 run_case never-validates 1 no VALIDATING

echo "publish-wait tests passed"
