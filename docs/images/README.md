# Images

The pictures the README shows, where they came from and how to make them again.
House rules: [MBanucu/phone-link-proxy#141](https://github.com/MBanucu/phone-link-proxy/issues/141).

| file | alt text | provenance |
|---|---|---|
| `autostart-row.png` | The DokeOS Auto Start Management screen: the Phone link proxy row with its switch on, and below it the CLI answering that Phone link proxy is allowed | Top: screenstream 0.5.1 frame `17`, `video_s 8.155` of run `bva-run`, Blackview XPLORE 2, Android 15 (DokeOS 4.2), 2026-11-30, APK sha256 `93839572e162f6081d6440333793b26576bb2f513bf45bc338583fd4c3efddba`. The screen was opened at `com.blackview.systemmanager/com.freeme.freemanager.autoboot.AutoStartMainActivity` and scrolled until the row was first, then a small scroll forced a frame and `capture event autostart:phone-link-proxy` marked it. Cropped to the toolbar, the vendor note and that one row (`y=72..394` of 1600) so no other installed package shows. Bottom: `cli/autostart-allow.sh --check "Phone link proxy"` run afterwards (it is read-only) in a 72-column xterm on a throwaway Xvfb display. 720x392, 64 KB. |

## How the hero was made

The screen the library and the CLI drive is the vendor's own list; the switch
is the state that decides whether the package starts after boot. The crop keeps
the toolbar, the vendor note and the `Phone link proxy` row, and nothing else:
the list below it is the owner's installed apps, which the house rules say not
to expose.

```console
$ adb shell am start -S -n com.blackview.systemmanager/com.freeme.freemanager.autoboot.AutoStartMainActivity
$ capture start --dir run --ui            # screenstream 0.5.1
$ adb shell input swipe 720 1800 720 1156 1500   # bring the row to the top
$ capture event autostart:phone-link-proxy
$ capture stop --dir run
$ capture frames --dir run --event autostart:phone-link-proxy --out frames
$ cli/autostart-allow.sh --check "Phone link proxy"
Phone link proxy is allowed
```

The status bar is outside the crop, so no notification or carrier appears.

## Not pictured

The `--toggle` before/after pair and the library's sample app are left for a
follow-up: the pair needs a re-registration on the owner's phone, which would
leave the row momentarily off, and the sample app needs to be installed.
