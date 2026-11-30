#!/usr/bin/env bash
# The CLI's contracts with a fake adb and a fake autostart screen: --toggle
# re-registers an already-on row (off, then on), --on leaves it alone, one
# label per invocation, and the check/off exit codes. No phone, no JDK.
set -u

ROOT=$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd) || exit 1
WORK=$(mktemp -d "${TMPDIR:-/tmp}/autostart-cli.XXXXXX") || exit 1
trap 'rm -rf "$WORK"' EXIT
BIN=$WORK/bin
STATE=$WORK/state
mkdir -p "$BIN" "$STATE"

cat > "$BIN/adb" <<'FAKE_ADB'
#!/bin/sh
set -u
state=${FAKE_STATE:?}
printf '%s\n' "$*" >> "$state/calls.log"
if [ "${1:-}" = "-s" ]; then
    shift 2
fi
case "${1:-}" in
    devices)
        printf 'List of devices attached\nFAKE0001\tdevice\n\n'
        ;;
    exec-out)
        # uiautomator dump: one app row plus a second row, switches aligned.
        on=$(cat "$state/on")
        cat <<XML
<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node text="Auto Start Management" bounds="[40,80][1400,160]" />
  <node text="Phone link proxy" bounds="[40,200][800,300]" />
  <node checkable="true" checked="$on" bounds="[1200,200][1350,300]" />
  <node text="Termux:Boot" bounds="[40,320][800,420]" />
  <node checkable="true" checked="false" bounds="[1200,320][1350,420]" />
</hierarchy>
XML
        ;;
    shell)
        shift
        case "${1:-}" in
            dumpsys) printf '  state=RUNNING_UNLOCKED\n' ;;
            pm) printf 'package:com.blackview.systemmanager\n' ;;
            input)
                shift
                if [ "${1:-}" = tap ]; then
                    printf '%s %s\n' "${2:-}" "${3:-}" >> "$state/taps.log"
                    # The first row's switch is centred at 1275,250.
                    if [ "${2:-}" = 1275 ] && [ "${3:-}" = 250 ]; then
                        if [ "$(cat "$state/on")" = true ]; then
                            echo false > "$state/on"
                        else
                            echo true > "$state/on"
                        fi
                    fi
                fi
                ;;
            wm) printf 'Physical size: 1440x3200\n' ;;
            am) : ;;
        esac
        ;;
esac
exit 0
FAKE_ADB
chmod +x "$BIN/adb"

failures=0
check() {
    local what=$1 ok=$2
    if [ "$ok" = 1 ]; then
        echo "ok   $what"
    else
        echo "FAIL $what"
        failures=$((failures + 1))
    fi
}

reset() {
    : > "$STATE/calls.log"
    : > "$STATE/taps.log"
    printf '%s\n' "${1:-true}" > "$STATE/on"
}

# run_case <name> <want-exit> -- <args...>
run_case() {
    local name=$1 want=$2
    shift 2
    [ "${1:-}" = "--" ] && shift
    OUT=$WORK/out
    ( cd "$ROOT" && env PATH="$BIN:$PATH" FAKE_STATE="$STATE" \
        timeout 60 bash cli/autostart-allow.sh "$@" ) > "$OUT" 2>&1
    CODE=$?
    if [ "$CODE" = "$want" ]; then
        check "$name exits $want" 1
    else
        check "$name exits $want (got $CODE)" 0
        sed 's/^/     | /' "$OUT"
    fi
}

tap_count() {
    if [ -f "$STATE/taps.log" ]; then
        grep -c . "$STATE/taps.log" || true
    else
        echo 0
    fi
}

# 1. --toggle on an already-on row takes it off and back on.
reset true
run_case "toggle an on row" 0 -- --toggle "Phone link proxy"
check "it tapped twice" "$([ "$(tap_count)" = 2 ] && echo 1 || echo 0)"
check "the row ends on" "$([ "$(cat "$STATE/on")" = true ] && echo 1 || echo 0)"
if grep -q 're-registered' "$OUT"; then
    check "it says re-registered" 1
else
    check "it says re-registered" 0
    sed 's/^/     | /' "$OUT"
fi

# 2. --toggle on an off row just turns it on.
reset false
run_case "toggle an off row" 0 -- --toggle "Phone link proxy"
check "it tapped once" "$([ "$(tap_count)" = 1 ] && echo 1 || echo 0)"
check "the row ends on" "$([ "$(cat "$STATE/on")" = true ] && echo 1 || echo 0)"

# 3. --on stays idempotent: no tap on an already-allowed row.
reset true
run_case "--on is idempotent" 0 -- --on "Phone link proxy"
check "--on did not tap" "$([ "$(tap_count)" = 0 ] && echo 1 || echo 0)"
if grep -q 'already allowed' "$OUT"; then
    check "--on says already allowed" 1
else
    check "--on says already allowed" 0
fi

# 4. A second label is a usage error, not a silent last-wins.
reset true
run_case "two labels are usage" 2 -- --toggle "Phone link proxy" "Termux:Boot"
if grep -q 'one label per invocation' "$OUT"; then
    check "the second label is named" 1
else
    check "the second label is named" 0
    sed 's/^/     | /' "$OUT"
fi
check "two labels tapped nothing" "$([ "$(tap_count)" = 0 ] && echo 1 || echo 0)"

# 5. --check reports the state without touching anything.
reset true
run_case "--check an on row" 0 -- --check "Phone link proxy"
check "--check did not tap" "$([ "$(tap_count)" = 0 ] && echo 1 || echo 0)"
reset false
run_case "--check an off row" 1 -- --check "Phone link proxy"
if grep -q 'is off' "$OUT"; then
    check "--check says off" 1
else
    check "--check says off" 0
fi

# 6. --off is still one tap and ends off.
reset true
run_case "--off turns it off" 0 -- --off "Phone link proxy"
check "--off ends off" "$([ "$(cat "$STATE/on")" = false ] && echo 1 || echo 0)"

if [ "$failures" -ne 0 ]; then
    echo "$failures failure(s)"
    exit 1
fi
echo "cli tests passed"
