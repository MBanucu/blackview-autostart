package io.github.mbanucu.blackviewautostart;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.ResultReceiver;

/**
 * Receives {@link BlackviewAutostart#ACTION_TOGGLE} from the app that owns this
 * process. The component is explicit and not exported, so another app cannot
 * drive the screen walk.
 *
 * <p>{@link BlackviewAutostart#apply} also attaches a {@link ResultReceiver};
 * the service answers through it once the row has settled. A request without
 * one behaves exactly as before.
 */
public final class AutostartCommand extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !BlackviewAutostart.ACTION_TOGGLE.equals(intent.getAction())) {
            return;
        }
        String label = intent.getStringExtra(BlackviewAutostart.EXTRA_LABEL);
        int mode = intent.getIntExtra(BlackviewAutostart.EXTRA_MODE,
                BlackviewAutostart.MODE_TOGGLE);
        AutostartService.request(label, mode, receiver(intent));
    }

    /** The reply channel, or null for the fire-and-forget calls. */
    @SuppressWarnings("deprecation")
    private static ResultReceiver receiver(Intent intent) {
        // getParcelableExtra(String) is deprecated on API 33 but minSdk is 29;
        // the typed overload needs a version branch for no gain here.
        return intent.getParcelableExtra(BlackviewAutostart.EXTRA_RECEIVER);
    }
}
