# blackview-autostart

![The DokeOS Auto Start Management screen: the Phone link proxy row with its switch on, and below it the CLI answering that Phone link proxy is allowed](docs/images/autostart-row.png)

The DokeOS autostart allowlist as a library instead of a shell script plus a
one-off app.

On a Blackview/DokeOS phone the autostart list is the gate that decides whether
a package runs after boot. Without an entry, the package is `stopped=true` and
`BVPFWLogger: AppAutoStartupPolicy` blocks its receiver; with one,
`LOCKED_BOOT_COMPLETED` arrives at about 27 s. The list is guarded by the
signature permission `com.freeme.freemanager.permission.ACCESS_INTERFACE`, so
neither adb nor an ordinary app can write it. Both routes here can only drive
the System Manager screen:

- the **library** walks the screen through an accessibility service;
- the **CLI** drives the same screen over adb with `uiautomator`.

The user still enables the accessibility service and still grants the row once.
This project automates the screen, not the vendor's signature.

## Modules

```
:lib     io.github.mbanucu:blackview-autostart   AAR, minSdk 29
:sample  a demo app the toggle drives
cli/     adb + uiautomator, no app installed
```

## Use the library

```java
if (!BlackviewAutostart.isSupported(context)) {
    // not DokeOS; stop with a named reason
}
if (!BlackviewAutostart.isAccessibilityEnabled(context)) {
    BlackviewAutostart.openAccessibilitySettings(context); // user enables it
}
BlackviewAutostart.requestToggle(context, "Phone link proxy"); // off and back on
BlackviewAutostart.requestAllowed(context, "Phone link proxy", true);
BlackviewAutostart.openPanel(context);

// The same request with a synchronous reply; a background thread only.
AutostartOutcome outcome = BlackviewAutostart.apply(
        context, "Phone link proxy", BlackviewAutostart.MODE_TOGGLE, 60_000);
String reply = outcome.format(); // result=allowed|blocked, label, before, after
```

The AAR's manifest contributes the accessibility service, the in-app command
receiver and the boot recorder, so a consumer app declares none of them. The
boot record answers the question the allowlist exists for:

```java
BootStart.Record boot = BootStart.lastBoot(context);
// boot.seen, boot.delayMs, boot.beforeUnlock, boot.signals
```

`requestToggle` is the re-registration step: DokeOS wants the row taken through
off and back on, because a reinstall silently invalidates an entry while the row
still reads on. `requestAllowed` leaves the row in one state.

The calls return `false` instead of queueing work when the phone is not DokeOS
or the service is not enabled. Nothing in the library enables the service, and
nothing writes the vendor allowlist.

`apply(context, label, mode, timeoutMs)` is the blocking form of the same
request: it attaches a `ResultReceiver`, waits for the service to settle the
row, and returns an `AutostartOutcome` whose `format()` is the reply a caller
can keep showing:

```
result=allowed
label=Phone link proxy
before=off
after=on
```

or `error=<message>` (`no switch for …`, `not found: …`, `accessibility service
is not enabled`, the support reason, or a timeout). Call it from a background
thread: on the main looper it returns `REFUSED` instead of blocking the UI, and
a service that is enabled but never reports ends in `TIMEOUT` rather than
hanging. The fire-and-forget calls send the same intent, without the receiver,
and keep their `true`/`false` contract.

The screen walk resolves a row by the ROM's stable view IDs first: the title
node `com.blackview.systemmanager:id/autoboot_item_title` is paired with the
switch `com.blackview.systemmanager:id/autoboot_item_switch` in that same row.
When a build exposes no such IDs, the walk falls back to the older pairing by
label and vertical bounds overlap, so a caller still only supplies the label.
The ID path never borrows a switch from a neighbouring row, and a row with no
switch is reported as `no switch`.

## CLI

```sh
export PHONE_SERIAL=...        # optional
cli/autostart-allow.sh --list
cli/autostart-allow.sh --check "Phone link proxy"
cli/autostart-allow.sh "Phone link proxy"        # allow it
cli/autostart-allow.sh --toggle "Phone link proxy" # off, then on
cli/autostart-allow.sh --off "Phone link proxy"
```

One label per invocation; a second one is a usage error instead of a silent
last-wins. `--on` (and the default) is idempotent and leaves an already-allowed
row alone. `--toggle` is the re-registration step: a reinstall invalidates the
DokeOS entry while the row still reads on, so the row has to go off and back
on. That is what the library's `MODE_TOGGLE` does in-process; the CLI now
covers the same case over adb.

Exit codes: `0` allowed/re-registered/already on/check found it on; `1` not
found or still off; `2` usage; `3` the list could not be read (locked phone, or
not the ROM this expects). The phone must be unlocked.

A published GitHub release also carries `cli/autostart-allow.sh` and its
`.sha256`, so the adb route is available from the tag as well as the source
tree.

## Build

```sh
export ANDROID_HOME="$HOME/android-sdk"
./gradlew :lib:assembleRelease :sample:assembleDebug
./gradlew :lib:publishToMavenLocal          # io.github.mbanucu:blackview-autostart:0.2.0
```

On Termux, point AGP at the bionic aapt2; the SDK's is glibc:

```sh
./gradlew -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2" \
    :lib:assembleRelease :sample:assembleDebug
```

Versions and SDK levels live in `gradle/libs.versions.toml`. AGP 9.5.2 and the
Gradle 9.9.2 wrapper are pinned as a pair.

## Publishing to Maven Central

The released coordinate is `io.github.mbanucu:blackview-autostart`. Publishing is
`.github/workflows/publish.yml`: publishing a GitHub release uploads the version
and waits until Central reports `PUBLISHED`. A manual dispatch can stop after the
upload (`stage`) so the deployment can be inspected before it becomes permanent.

One-time setup, before the first upload:

1. **Namespace** — at [central.sonatype.com](https://central.sonatype.com), sign
   in with GitHub and verify the `io.github.mbanucu` namespace. Without it every
   upload fails validation. This is the same verified namespace as
   [screenstream](https://github.com/MBanucu/screenstream).
2. **Signing key** — put the public half on a keyserver Central can reach
   (`keyserver.ubuntu.com`); Central validates every `.asc` against it.
3. **Secrets** — in the repository's Actions secrets (or on the `maven`
   environment): `SIGNING_KEY` (armored private key, no passphrase),
   `MAVEN_CENTRAL_USERNAME` and `MAVEN_CENTRAL_PASSWORD` (a portal user token
   from **Account → Generate User Token**). `SIGNING_PASSWORD` is optional and
   only needed for a passphrase-protected key.

The first release is two runs of the same tag: dispatch `stage` and check the
deployment in the portal, then dispatch `publish` to release it and wait. After
that, publishing a GitHub release does both. The tag is the version (`v0.1.1` →
`0.1.1`) and must be a bare `X.Y.Z`; `libs.versions.toml`'s `projectVersion`
must agree with it. Publishing a release also runs
`.github/workflows/release-cli.yml`, which attaches `cli/autostart-allow.sh` and
its `.sha256` to that release only.

**A version is permanent.** Once a version is published (0.1.0 is) it can never
be replaced or deleted; a fix is a new patch version, never a moved tag.
`0.1.1` is the version that pairs rows by the vendor IDs; consumers that need
that matching pin `0.1.1`, while `0.1.0` only has the label/overlap walk.
`0.2.0` adds `apply()` and `AutostartOutcome`, so a consumer can keep a
synchronous "what happened" reply without its own walker; it is additive over
`0.1.1` (every 0.1.1 signature and constant is unchanged). See
[CHANGELOG.md](CHANGELOG.md), plus
[docs/publishing.md](docs/publishing.md) for the full runbook, the local bundle
command, and recovery from a half-finished release.

`MBanucu/wireless-adb-keeper` [issue #94](https://github.com/MBanucu/wireless-adb-keeper/issues/94)
and [issue #113](https://github.com/MBanucu/wireless-adb-keeper/issues/113)
consume this library, so a release is what lets them pin a real coordinate
instead of a local build.

Without secrets, the bundle can be built and checked locally, and the tests run
in CI:

```sh
bash publish.sh            # signs, checksums and zips lib/build/m2repo's output
bash tests/run.sh          # tag-to-version cases and a throwaway-key bundle check
```

## Acceptance still open

- `0.1.0` is on Maven Central. The ID-scoped matching and the release-attached
  CLI ship as `0.1.1`; `apply()` and `AutostartOutcome` ship as `0.2.0`. Neither
  newer version has been published yet, so a consumer that needs them must wait
  or build locally.
- The outcome path is covered on the JVM (the refusal decision and the reply
  text) but the `ResultReceiver` hop and the reply from a real walk are
  device-only: they need the XPLORE 2 with the service enabled.
- The sample toggle has not been run against the XPLORE 2 in this checkout.
  Device tests for allowlist off (blocked) and on (toggled) come before a
  release.

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).
