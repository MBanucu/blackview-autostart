package io.github.mbanucu.blackviewautostart.sample;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import io.github.mbanucu.blackviewautostart.AutostartOutcome;
import io.github.mbanucu.blackviewautostart.BlackviewAutostart;
import io.github.mbanucu.blackviewautostart.BootStart;

/**
 * The manual acceptance test from blackview-autostart#1: with the service
 * enabled and a DokeOS phone, toggling a label must move its switch through off
 * and back on. Without the vendor allowlist, the boot record is the other thing
 * this screen shows.
 */
public final class MainActivity extends Activity {

    private EditText label;
    private TextView status;
    private TextView outcome;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        status = new TextView(this);
        status.setTextSize(15);
        root.addView(status);

        // The device suite reads this node: it holds AutostartOutcome.format()
        // from the blocking apply() call, so the assertion is the library's own
        // reply rather than a toast the test cannot see.
        outcome = new TextView(this);
        outcome.setId(R.id.outcome);
        outcome.setTextSize(15);
        outcome.setText("outcome: none yet");
        root.addView(outcome);

        label = new EditText(this);
        label.setInputType(InputType.TYPE_CLASS_TEXT);
        label.setText("Phone link proxy");
        label.setHint("exact app label in System Manager");
        root.addView(label);

        root.addView(button("Enable accessibility service", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                BlackviewAutostart.openAccessibilitySettings(MainActivity.this);
            }
        }));
        root.addView(button("Open autostart panel", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (!BlackviewAutostart.openPanel(MainActivity.this)) {
                    toast("System Manager has no autostart panel");
                }
            }
        }));
        Button toggle = button("Toggle off and back on", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                apply(BlackviewAutostart.MODE_TOGGLE);
            }
        });
        toggle.setId(R.id.toggle);
        root.addView(toggle);
        Button block = button("Block (leave off)", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                apply(BlackviewAutostart.MODE_OFF);
            }
        });
        block.setId(R.id.block);
        root.addView(block);
        Button allow = button("Leave allowed", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                apply(BlackviewAutostart.MODE_ON);
            }
        });
        allow.setId(R.id.allow);
        root.addView(allow);

        setContentView(root);
    }

    private Button button(String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(listener);
        return button;
    }

    /**
     * The blocking form of the request, off the main thread, so the screen
     * shows what {@link AutostartOutcome#format()} says happened. A test reads
     * that text; a person sees it too.
     */
    private void apply(final int mode) {
        final String target = label.getText().toString().trim();
        if (!BlackviewAutostart.isSupported(this)) {
            toast("This is not a DokeOS build");
            return;
        }
        if (!BlackviewAutostart.isAccessibilityEnabled(this)) {
            toast("Enable the accessibility service first");
            return;
        }
        outcome.setText("outcome: running " + target + "…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final AutostartOutcome result = BlackviewAutostart.apply(
                        MainActivity.this, target, mode, 60_000);
                final String text = result.format();
                Log.i("AutostartSample", text);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        outcome.setText(text);
                    }
                });
            }
        }, "autostart-sample").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (status == null) {
            return;
        }
        BootStart.Record boot = BootStart.lastBoot(this);
        status.setText("System Manager: "
                + (BlackviewAutostart.isSupported(this) ? "found" : "missing")
                + "\nAccessibility service: "
                + (BlackviewAutostart.isAccessibilityEnabled(this) ? "enabled" : "off")
                + "\n" + boot);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
