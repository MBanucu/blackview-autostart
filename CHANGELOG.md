# Changelog

## 0.3.0 — CLI re-registration

The adb CLI can now do the off-and-back-on re-registration the library has had
as `MODE_TOGGLE`, so the separate `phone-tools/autotoggle` app is no longer
needed for the post-install step. The library API is unchanged.

### Added

- `cli/autostart-allow.sh --toggle "<label>"`: an already-on row is turned off,
  waited for, and turned back on; a row that is off is turned on once. `--on`
  and the default stay idempotent.
- One label per invocation is the contract: a second label exits `2` instead of
  silently driving only the last one.
- `tests/test_cli.sh`: a fake `adb` and autostart screen cover both toggle
  starts, the `--on` no-op, the second-label refusal, `--check` on/off and
  `--off`. It runs from `tests/run.sh`, so the existing CI job needs no JDK.

## 0.2.0 — outcome reporting

The library can now answer "what happened", so a consumer no longer needs its
own screen walker to keep the reply its users and scripts read.

### Added

- `BlackviewAutostart.apply(Context, String label, int mode, long timeoutMs)`:
  the blocking form of `requestToggle`/`requestAllowed`. It sends the same
  explicit, non-exported `ACTION_TOGGLE` intent to `AutostartCommand` with a
  `ResultReceiver` attached, waits for the service to settle the row, and
  returns the outcome. Background threads only; on the main looper it returns
  `REFUSED` immediately instead of blocking the UI. A non-positive timeout
  means `DEFAULT_TIMEOUT_MS` (120 s), and a service that never reports ends in
  `TIMEOUT` rather than hanging.
- `AutostartOutcome`, an immutable value with `state()`, `label()`, `before()`,
  `after()` and `message()`, plus `format()` — a pure function that renders the
  consumer's existing text:

  ```
  result=allowed
  label=<label>
  before=off
  after=on
  ```

  or `result=blocked` in the same shape, or `error=<message>` for
  `NO_SWITCH`, `NOT_FOUND`, `UNSUPPORTED`, `SERVICE_OFF`, `TIMEOUT`, `REFUSED`
  and `ERROR`.
- `BlackviewAutostart.EXTRA_RECEIVER` (internal to `apply`) and
  `BlackviewAutostart.DEFAULT_TIMEOUT_MS`.
- `AutostartService` reports exactly once per request, on the walk thread that
  already existed, after the row has settled — including the `waitChecked`
  paths.

### Why

`MBanucu/wireless-adb-keeper#113` deletes its local walker
(`AutostartSetup.java` + `AutostartAccess.java`) and consumes this library. Its
control surface returns a synchronous `result=allowed` / `result=blocked` /
`error=...` reply, and the fire-and-forget calls could only say "queued". With
`apply()` the consumer keeps that reply and loses no behaviour.

### Compatibility

Additive only. `requestToggle`, `requestAllowed`, `request`, `ACTION_TOGGLE`,
`EXTRA_LABEL`, `EXTRA_MODE` and `MODE_*` keep their signatures, return values
and intent contents; the fire-and-forget path still sends exactly the same
extras, minus the receiver. `AutostartService.request(String, int)` still
exists and delegates. The new classes are new types, so nothing existing is
recompiled differently.

### Verified

`./gradlew --no-daemon :lib:test :lib:assembleRelease` and
`bash tests/run.sh`, with device-free tests for `AutostartOutcome.format()`
(14), the `apply()` refusal decision (10) and the pre-existing 35. The
`ResultReceiver` hop and a real XPLORE 2 walk remain device-only.

## 0.1.1

- Rows are paired by the ROM's stable IDs (`autoboot_item_title` with
  `autoboot_item_switch` in the same row); the label/vertical-overlap pairing
  remains the fallback for builds without IDs.
- Device-free test seams for `RowMatcher`, `Support`, `Target`, `BootRecord`
  and `AccessibilityCheck`.

## 0.1.0

- First release: the accessibility-service screen walk, `requestToggle`,
  `requestAllowed`, `openPanel`, the boot record and the adb CLI.
