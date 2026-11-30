#!/usr/bin/env python3
"""Record one XPLORE 2 autostart off/on toggle with the library and screenstream.

The suite installs the sample, enables the sample's accessibility service (the
AAR contributes it), starts one screenstream run, taps the sample's `toggle` button by
resource id, waits for ``AutostartOutcome.format()`` and then reads the row's own
checked states from the recorded ``ui-*.json`` snapshots. The row and the
accessibility settings are put back before it exits.

The phone half needs a device; ``--check`` is the device-free probe the CI job
runs: it exits 0 when a device is reachable and 3 when there is none, and it
never claims a pass for a run that did not happen.

The reboot half of the issue is deliberately not covered: a reboot would drop
the phone link that is this machine's uplink. ``BootRecordTest`` covers the
record's shape; the boot path needs its own scheduled run.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
SAMPLE_PACKAGE = "io.github.mbanucu.blackviewautostart.sample"
SAMPLE_ACTIVITY = SAMPLE_PACKAGE + "/.MainActivity"
SERVICE = (SAMPLE_PACKAGE
           + "/io.github.mbanucu.blackviewautostart.AutostartService")
DEFAULT_LABEL = "Phone link proxy"
DEFAULT_SAMPLE_APK = ROOT / "sample/build/outputs/apk/debug/sample-debug.apk"
CLI = ROOT / "cli/autostart-allow.sh"

#: The APK the run installs. 0.5.1 is the current release; its SHA keeps the
#: suite from recording whatever happened to be on the phone.
SCREENSTREAM_VERSION = "0.5.1"
SCREENSTREAM_SHA256 = (
    "93839572e162f6081d6440333793b26576bb2f513bf45bc338583fd4c3efddba")
DEFAULT_SCREENSTREAM_APK = Path(
    os.environ.get("SCREENSTREAM_APK",
                   Path.home() / ".cache/adb-harness/screenstream-0.5.1.apk"))

ADB = os.environ.get("ADB", "adb")
EXIT_FAIL = 1
EXIT_USAGE = 2
EXIT_SKIP = 3
EXIT_MISSING = 4


class SuiteError(RuntimeError):
    """A precondition or an assertion failed; the message says which."""


def say(text):
    print(text, flush=True)


def adb_argv(serial, *args):
    return [ADB] + (["-s", serial] if serial else []) + [str(a) for a in args]


def adb(serial, *args, check=True):
    done = subprocess.run(adb_argv(serial, *args), text=True,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if check and done.returncode != 0:
        raise SuiteError("adb %s failed: %s"
                         % (" ".join(str(a) for a in args),
                            (done.stderr or done.stdout).strip()))
    return done


def sh(serial, *args):
    return adb(serial, "shell", *args).stdout


def devices():
    try:
        done = subprocess.run([ADB, "devices"], text=True,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    except FileNotFoundError:
        return None
    if done.returncode != 0:
        return []
    found = []
    for line in done.stdout.splitlines()[1:]:
        fields = line.split()
        if len(fields) >= 2 and fields[1] == "device":
            found.append(fields[0])
    return found


def probe(requested):
    found = devices()
    if found is None:
        say("skip: adb is not installed, so no phone can be reached")
        return EXIT_SKIP
    if not found:
        say("skip: no adb device attached")
        return EXIT_SKIP
    if requested and requested not in found:
        say("skip: %s is not attached (attached: %s)"
            % (requested, ", ".join(found)))
        return EXIT_SKIP
    serial = requested or ("XPLO2EEA0001541" if "XPLO2EEA0001541" in found
                           else found[0])
    say("device: %s" % serial)
    return 0


def package_installed(serial, package):
    # `pm path` exits 1 when the package is absent; that is the answer, not an
    # error.
    done = adb(serial, "shell", "pm", "path", package, check=False)
    return "package:" in done.stdout


def read_setting(serial, namespace, key):
    return sh(serial, "settings", "get", namespace, key).strip()


def norm_setting(value):
    """Android writes ``null`` for an unset secure setting."""
    return None if value in ("", "null") else value


def write_setting(serial, namespace, key, value):
    if value in ("", "null"):
        sh(serial, "settings", "delete", namespace, key)
    else:
        sh(serial, "settings", "put", namespace, key, value)


def start_sample(serial, restart=True):
    # A restart re-reads the status line in onResume. After the accessibility
    # service is enabled, do NOT force-stop: that tears the service down and
    # Android clears the setting with it.
    if restart:
        adb(serial, "shell", "am", "force-stop", SAMPLE_PACKAGE, check=False)
    adb(serial, "shell", "am", "start", "-W", "-n", SAMPLE_ACTIVITY)
    time.sleep(2)


def enable_service(serial):
    """Append the sample's service to whatever screenstream already enabled."""
    current = read_setting(serial, "secure", "enabled_accessibility_services")
    services = [] if current in ("", "null") else current.split(":")
    if SERVICE not in services:
        services.append(SERVICE)
    sh(serial, "settings", "put", "secure", "enabled_accessibility_services",
       ":".join(services))
    sh(serial, "settings", "put", "secure", "accessibility_enabled", "1")


def wait_service(serial, timeout=20.0):
    """Wait until Android has bound the sample's service.

    The setting is written first and the manager binds a moment later; a
    sample resumed in between reads ``Accessibility service: off`` and the
    library refuses. ``Autostart toggle`` is the label the AAR declares.
    """
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if "Autostart toggle" in sh(serial, "dumpsys", "accessibility"):
            return
        time.sleep(0.5)
    raise SuiteError("the sample's accessibility service did not bind within "
                     "%.0f s" % timeout)


def clear_log(serial):
    adb(serial, "logcat", "-c", check=False)


def logged_outcome(serial):
    """The sample's ``AutostartOutcome.format()`` from its own ``Log.i``."""
    done = adb(serial, "logcat", "-d", "-v", "raw", "-s", "AutostartSample:I",
               check=False)
    lines = [line.strip() for line in done.stdout.splitlines() if line.strip()]
    for index, line in enumerate(lines):
        if line.startswith("result=") or line.startswith("error="):
            block = lines[index:index + 4]
            return "\n".join(block)
    return None


def wait_outcome(serial, timeout=90.0):
    deadline = time.monotonic() + timeout
    seen = None
    while time.monotonic() < deadline:
        seen = logged_outcome(serial)
        if seen:
            return seen
        time.sleep(1.0)
    raise SuiteError("the sample logged no outcome within %.0f s%s"
                     % (timeout, "" if seen is None else ": %r" % seen))


def outcome_field(text, key):
    match = re.search(r"^%s=(.*)$" % re.escape(key), text, re.MULTILINE)
    return match.group(1).strip() if match else None


def cli(serial, *args):
    done = subprocess.run(["bash", str(CLI), "--serial", serial, *args],
                          text=True, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE)
    return done


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Record the XPLORE 2 autostart off/on toggle.")
    parser.add_argument("--serial", default=os.environ.get("PHONE_SERIAL", ""))
    parser.add_argument("--label", default=DEFAULT_LABEL,
                        help="the System Manager row (default: %(default)s)")
    parser.add_argument("--sample-apk", default=str(DEFAULT_SAMPLE_APK))
    parser.add_argument("--screenstream-apk", default=str(DEFAULT_SCREENSTREAM_APK))
    parser.add_argument("--out", default="",
                        help="run directory (default: tests/out/<utc stamp>)")
    parser.add_argument("--check", action="store_true",
                        help="only probe for a device; 0 attached, 3 skipped")
    args = parser.parse_args(argv)

    if args.check:
        return probe(args.serial)

    code = probe(args.serial)
    if code != 0:
        return code
    found = devices() or []
    serial = args.serial or ("XPLO2EEA0001541" if "XPLO2EEA0001541" in found
                             else found[0])
    if not serial:
        say("skip: no adb device attached")
        return EXIT_SKIP

    sample = Path(args.sample_apk)
    screenstream = Path(args.screenstream_apk)
    if not sample.is_file():
        say("missing the sample APK %s; run ./gradlew :sample:assembleDebug"
            % sample)
        return EXIT_MISSING
    if not screenstream.is_file():
        say("missing the screenstream APK %s; set SCREENSTREAM_APK to a "
            "screenstream-%s.apk" % (screenstream, SCREENSTREAM_VERSION))
        return EXIT_MISSING
    try:
        from screenstream_client.run import Run
    except ImportError as failed:
        say("screenstream-client is not installed (%s); pip install "
            "screenstream-client" % failed)
        return EXIT_MISSING

    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    out = Path(args.out) if args.out else ROOT / "tests/out" / stamp
    out.mkdir(parents=True, exist_ok=True)

    original_services = read_setting(
        serial, "secure", "enabled_accessibility_services")
    original_enabled = read_setting(serial, "secure", "accessibility_enabled")
    was_installed = package_installed(serial, SAMPLE_PACKAGE)
    run = None
    stopped = False
    outcome = None
    before = after = None
    switch_states = []
    switched = False
    failure = None

    say("run: %s" % out)
    try:
        # Always install the APK this run was given; otherwise an older
        # sample on the phone would be tested and its missing ids would look
        # like a selector bug. CI signs each debug build with a different
        # throwaway key, so reinstall over an older build needs an uninstall.
        if was_installed:
            adb(serial, "uninstall", SAMPLE_PACKAGE, check=False)
        say("install: %s" % sample)
        adb(serial, "install", str(sample))
        start_sample(serial)

        say("record: screenstream %s" % SCREENSTREAM_VERSION)
        run = Run(out=out, serial=serial, apk=screenstream,
                  version=SCREENSTREAM_VERSION,
                  sha256=SCREENSTREAM_SHA256,
                  record=True, ui_record=True)
        run.start()
        enable_service(serial)
        wait_service(serial)
        start_sample(serial, restart=False)

        run.mark("sample-ready")

        def apply_mode(selector, expected):
            """Tap one sample button and return the library's settled reply.

            The first cold open of the vendor list can race the row
            population; a second attempt walks a warm list. The vendor list
            is in front when the call returns, so snapshot it before bringing
            the sample forward again: that is the row state the assertion
            reads.
            """
            last = None
            for attempt in (1, 2):
                start_sample(serial, restart=False)
                run.mark("%s-%d" % (expected, attempt))
                clear_log(serial)
                say("tap: %s (%s), attempt %d" % (selector, expected, attempt))
                run.tap_id(selector)
                last = wait_outcome(serial)
                say(last)
                if not last.startswith("error=not found"):
                    run.snapshot()
                    return last
            return last

        off_outcome = apply_mode("block", "off")
        on_outcome = apply_mode("allow", "on")
        outcome = on_outcome

        before = outcome_field(off_outcome, "before")
        after = outcome_field(on_outcome, "after")
        if not off_outcome.startswith("result="):
            raise SuiteError("the library did not settle the off row: %s"
                             % off_outcome)
        if outcome_field(off_outcome, "after") != "off":
            raise SuiteError("the off request ended with after=%r, not off"
                             % outcome_field(off_outcome, "after"))
        if not on_outcome.startswith("result="):
            raise SuiteError("the library did not settle the on row: %s"
                             % on_outcome)
        if after != "on":
            raise SuiteError("the on request ended with after=%r, not on" % after)

        start_sample(serial, restart=False)
        snapshot = run.snapshot()
        shown = json.loads(Path(snapshot).read_text(encoding="utf-8"))
        sys.path.insert(0, str(HERE))
        import report as report_module
        shown_text = report_module.outcome_text(shown)
        if shown_text != on_outcome:
            raise SuiteError(
                "the activity shows %r, the library logged %r"
                % (shown_text, on_outcome))
        run.mark("outcome")
        stopped = run.stop() is not None
    except (SuiteError, OSError) as failed:
        failure = str(failed)
    finally:
        if run is not None and not stopped:
            try:
                run.stop(raise_errors=False)
            except BaseException as failed:  # noqa: BLE001 - reported below
                failure = failure or ("stop: %s" % failed)
        # The run restored its own settings; these are the belt and braces for
        # a start that failed before it read them, and they are verified.
        try:
            write_setting(serial, "secure", "enabled_accessibility_services",
                          original_services)
            write_setting(serial, "secure", "accessibility_enabled",
                          original_enabled)
        except SuiteError as failed:
            failure = failure or ("accessibility restore: %s" % failed)
        try:
            adb(serial, "shell", "am", "force-stop", SAMPLE_PACKAGE,
                check=False)
            if not was_installed:
                adb(serial, "uninstall", SAMPLE_PACKAGE, check=False)
        except SuiteError:
            pass

    sys.path.insert(0, str(HERE))
    try:
        import report as report_module
        documents = report_module.read_snapshots(out)
        switch_states = report_module.switch_sequence(documents, args.label)
    except Exception as failed:  # noqa: BLE001 - the evidence is best effort
        report_module = None
        failure = failure or ("reading snapshots: %s" % failed)

    # The row is only known after the run, so its restore is last and explicit.
    observed = switch_states[0] if switch_states else None
    original_row = before or ("on" if observed else "off" if observed is False
                              else None)
    restore_note = "left as found"
    if original_row == "off":
        say("restore: row off")
        done = cli(serial, "--off", args.label)
        restore_note = "off (cli exit %d)" % done.returncode
        if done.returncode not in (0, 1):
            failure = failure or ("row restore failed: %s"
                                  % (done.stderr or done.stdout).strip())
    elif original_row == "on" and after != "on":
        say("restore: row on")
        done = cli(serial, "--on", args.label)
        restore_note = "on (cli exit %d)" % done.returncode
        if done.returncode not in (0, 1):
            failure = failure or ("row restore failed: %s"
                                  % (done.stderr or done.stdout).strip())
    elif original_row == "on":
        restore_note = "on (the toggle ended on)"

    transitions = []
    for state in switch_states:
        if not transitions or transitions[-1] != state:
            transitions.append(state)
    switched = (False in transitions
                and transitions.index(False) + 1 < len(transitions)
                and transitions[transitions.index(False) + 1] is True)
    if not failure and not switched:
        failure = ("the recorded row never showed off then on: %r"
                   % transitions)

    document = {
        "serial": serial,
        "label": args.label,
        "outcome": outcome,
        "before": before,
        "after": after,
        "switch_states": switch_states,
        "transitions": transitions,
        "switched": switched,
        "restore": {
            "row": restore_note,
            "accessibility_services": read_setting(
                serial, "secure", "enabled_accessibility_services"),
            "accessibility_enabled": read_setting(
                serial, "secure", "accessibility_enabled"),
            "expected_services": original_services,
            "expected_enabled": original_enabled,
            "sample_installed_before": was_installed,
        },
        "reboot": "not covered: a reboot would drop the phone link; "
                  "BootRecordTest covers the record's shape",
        "failure": failure,
    }
    (out / "report.json").write_text(
        json.dumps(document, indent=2) + "\n", encoding="utf-8")
    say("evidence: %s/report.json" % out)
    say("switch: %r -> %r" % (before, after))
    say("recorded states: %r" % transitions)

    if (norm_setting(document["restore"]["accessibility_services"])
            != norm_setting(original_services)):
        failure = failure or ("accessibility services were not restored: %r"
                              % document["restore"]["accessibility_services"])
    if failure:
        say("FAIL: %s" % failure)
        return EXIT_FAIL
    say("PASS: %s %r -> %r" % (args.label, before, after))
    return 0


if __name__ == "__main__":
    sys.exit(main())
