package io.github.mbanucu.blackviewautostart;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.ResultReceiver;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityManager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The supported entry points for DokeOS's autostart allowlist.
 *
 * <p>The allowlist is vendor-gated: it is guarded by a signature permission
 * ({@code com.freeme.freemanager.permission.ACCESS_INTERFACE}) that neither adb
 * nor an ordinary app can hold, so nothing here writes it. The library can only
 * drive the System Manager screen — with the accessibility service, or the
 * caller can drive the same screen over adb with {@code cli/autostart-allow.sh}.
 *
 * <p>The accessibility service has to be enabled by the user. This class never
 * enables it; {@link #openAccessibilitySettings(Context)} takes the user to the
 * screen and stops there.
 */
public final class BlackviewAutostart {

    private static final String TAG = "BlackviewAutostart";

    /** Package that owns the DokeOS System Manager. */
    public static final String MANAGER_PACKAGE = "com.blackview.systemmanager";

    /** The exported autostart page, when the ROM has one. */
    public static final String AUTOSTART_ACTIVITY =
            MANAGER_PACKAGE + "/com.freeme.freemanager.autoboot.AutoStartMainActivity";

    /** The launcher activity, used as the fallback path. */
    public static final String MAIN_ACTIVITY = MANAGER_PACKAGE + "/.MainActivity";

    /** Ordered broadcast sent by {@link #requestToggle(Context, String)}. */
    public static final String ACTION_TOGGLE =
            "io.github.mbanucu.blackviewautostart.TOGGLE";

    /** The row label to act on. */
    public static final String EXTRA_LABEL = "label";

    /** One of {@link #MODE_TOGGLE}, {@link #MODE_ON}, {@link #MODE_OFF}. */
    public static final String EXTRA_MODE = "mode";

    /**
     * The {@link ResultReceiver} {@link #apply} attaches so the service can
     * answer on the request's own thread. Internal to {@code apply}: a caller
     * that sends {@link #ACTION_TOGGLE} itself leaves it out and gets the
     * fire-and-forget behaviour, exactly as before.
     */
    public static final String EXTRA_RECEIVER = "receiver";

    /** How long {@link #apply} waits when the caller passes a non-positive timeout. */
    public static final long DEFAULT_TIMEOUT_MS = 120_000L;

    /** Off then on: what makes the vendor write the row again. */
    public static final int MODE_TOGGLE = 0;

    /** Leave the row allowed. */
    public static final int MODE_ON = 1;

    /** Leave the row not allowed. */
    public static final int MODE_OFF = 2;

    private BlackviewAutostart() {
    }

    /**
     * Whether this looks like a DokeOS build with the System Manager the screen
     * walk expects. A false result is a named reason to stop, not a fallback.
     */
    public static boolean isSupported(Context context) {
        return support(context).supported;
    }

    /** Whether the user has enabled {@link AutostartService} in Settings. */
    public static boolean isAccessibilityEnabled(Context context) {
        AccessibilityManager manager =
                (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (manager == null) {
            return false;
        }
        List<AccessibilityServiceInfo> enabled =
                manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
        if (enabled == null) {
            return false;
        }
        List<String> components = new ArrayList<>();
        for (AccessibilityServiceInfo info : enabled) {
            if (info.getResolveInfo() == null || info.getResolveInfo().serviceInfo == null) {
                continue;
            }
            components.add(AccessibilityCheck.component(
                    info.getResolveInfo().serviceInfo.packageName,
                    info.getResolveInfo().serviceInfo.name));
        }
        ComponentName expected = new ComponentName(context, AutostartService.class);
        return AccessibilityCheck.isEnabled(
                AccessibilityCheck.component(expected.getPackageName(), expected.getClassName()),
                components);
    }

    /**
     * The package check the public method has always used, plus the pure
     * support decision. The manager remains the only positive signal.
     */
    private static Support.Detection support(Context context) {
        boolean installed;
        try {
            context.getPackageManager().getPackageInfo(MANAGER_PACKAGE, 0);
            installed = true;
        } catch (PackageManager.NameNotFoundException missing) {
            installed = false;
        }
        return Support.detect(Build.DISPLAY, installed);
    }

    /** Opens Android's accessibility settings so the user can enable the service. */
    public static void openAccessibilitySettings(Context context) {
        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    /**
     * Opens System Manager's autostart list without toggling anything.
     *
     * @return false when the vendor activity is missing and the launcher
     *     fallback also could not be opened.
     */
    public static boolean openPanel(Context context) {
        if (startVendor(context, AUTOSTART_ACTIVITY)) {
            return true;
        }
        return startVendor(context, MAIN_ACTIVITY);
    }

    /**
     * Asks the accessibility service to take the row through off and back on.
     * This is the DokeOS re-registration step, not a plain switch flip.
     *
     * @return false when the service is not enabled, the label is blank, or the
     *     phone is not a DokeOS build. The request is not queued in that case;
     *     a caller that wants to prompt for the service should check
     *     {@link #isAccessibilityEnabled(Context)} first. For the outcome of
     *     the same request, call {@link #apply} from a background thread.
     */
    public static boolean requestToggle(Context context, String label) {
        return request(context, label, MODE_TOGGLE);
    }

    /**
     * Asks the accessibility service to leave the row in the requested state.
     *
     * @param allowed true to leave it allowed, false to remove the allowance.
     */
    public static boolean requestAllowed(Context context, String label, boolean allowed) {
        return request(context, label, allowed ? MODE_ON : MODE_OFF);
    }

    /**
     * The blocking form of {@link #requestToggle}: sends the same explicit,
     * non-exported command to {@link AutostartCommand} together with a
     * {@link ResultReceiver}, waits for the service to settle the row, and
     * returns what happened. A caller can keep its own "what happened" reply
     * without walking the screen itself.
     *
     * <p>Only a background thread may call this: it blocks for as long as the
     * screen walk takes. When {@code Looper.myLooper()} is the main looper the
     * call returns {@link AutostartOutcome.State#REFUSED} immediately instead
     * of freezing the UI.
     *
     * <p>Refused before anything is sent, with the same reasons
     * {@link #requestToggle} uses: a blank label
     * ({@link AutostartOutcome.State#REFUSED}), a build without the vendor
     * System Manager ({@link AutostartOutcome.State#UNSUPPORTED}) and a
     * disabled accessibility service ({@link AutostartOutcome.State#SERVICE_OFF}).
     * An enabled but unconnected service ends in
     * {@link AutostartOutcome.State#TIMEOUT} rather than hanging forever.
     *
     * <p>At most one request is outstanding: the service queues the latest one
     * while it connects, as it always has.
     *
     * @param mode one of {@link #MODE_TOGGLE}, {@link #MODE_ON}, {@link #MODE_OFF}
     * @param timeoutMs how long to wait for the reply; a non-positive value
     *     means {@link #DEFAULT_TIMEOUT_MS}
     * @return the settled row state, or the named reason it did not settle
     */
    public static AutostartOutcome apply(Context context, String label, int mode,
            long timeoutMs) {
        ApplyPlan plan = ApplyPlan.of(label, support(context),
                isAccessibilityEnabled(context), onMainThread());
        if (plan.refusal != null) {
            Log.i(TAG, plan.refusal.format());
            return plan.refusal;
        }
        final long wait = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        final CountDownLatch settled = new CountDownLatch(1);
        final AtomicReference<AutostartOutcome> reply = new AtomicReference<>();
        // A null Handler is deliberate: the framework invokes
        // onReceiveResult on the thread that calls send(), which is the
        // service's existing request thread. No extra thread, no main hop.
        ResultReceiver receiver = new ResultReceiver(null) {
            @Override
            protected void onReceiveResult(int resultCode, Bundle resultData) {
                AutostartOutcome outcome = AutostartOutcome.fromBundle(resultData);
                if (outcome != null) {
                    reply.set(outcome);
                }
                settled.countDown();
            }
        };
        Intent intent = command(context, plan.label, mode);
        intent.putExtra(EXTRA_RECEIVER, receiver);
        context.sendBroadcast(intent);
        try {
            if (!settled.await(wait, TimeUnit.MILLISECONDS)) {
                AutostartOutcome late = AutostartOutcome.timeout(plan.label, wait);
                Log.i(TAG, late.format());
                return late;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return AutostartOutcome.error(plan.label,
                    "interrupted while waiting for the accessibility service");
        }
        AutostartOutcome outcome = reply.get();
        if (outcome == null) {
            return AutostartOutcome.error(plan.label,
                    "the accessibility service replied without an outcome");
        }
        Log.i(TAG, outcome.format());
        return outcome;
    }

    private static boolean request(Context context, String label, int mode) {
        Target target = Target.parse(label);
        if (target == null) {
            return false;
        }
        Support.Detection support = support(context);
        if (!support.supported) {
            Log.i(TAG, support.reason);
            return false;
        }
        if (!isAccessibilityEnabled(context)) {
            return false;
        }
        context.sendBroadcast(command(context, target.label, mode));
        return true;
    }

    /** The one intent both the fire-and-forget and the blocking calls send. */
    private static Intent command(Context context, String label, int mode) {
        Intent intent = new Intent(ACTION_TOGGLE);
        intent.setComponent(new ComponentName(context, AutostartCommand.class));
        intent.putExtra(EXTRA_LABEL, label);
        intent.putExtra(EXTRA_MODE, mode);
        return intent;
    }

    private static boolean onMainThread() {
        Looper main = Looper.getMainLooper();
        return main != null && Looper.myLooper() == main;
    }

    private static boolean startVendor(Context context, String component) {
        ComponentName name = ComponentName.unflattenFromString(component);
        if (name == null) {
            return false;
        }
        Intent intent = new Intent(Intent.ACTION_MAIN).setComponent(name);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (context.getPackageManager().resolveActivity(intent, 0) == null) {
            return false;
        }
        context.startActivity(intent);
        return true;
    }
}
