package com.samsung.android.app.telephonyui;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Behaves like the SIM manager of a Galaxy S25 Ultra: the same rows, names and questions. It writes to
 * the log what it was told to do, and "WRONG" for everything the app has no business to press.
 */
public class SimPageActivity extends Activity {

    private static final boolean[] ON = {true, true};

    private final Switch[] switches = new Switch[2];

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout list = column();
        list.setPadding(dp(16), dp(96), dp(16), dp(48));
        list.addView(text("SIM manager", 22, null));
        list.addView(text("SIM cards", 14, null));
        String first = Settings.Global.getString(getContentResolver(), "sim_page_first");
        list.addView(sim(0, "SIM 1", first == null ? "T-Mobile" : first));
        list.addView(sim(1, "SIM 2", "airtel"));
        list.addView(text("Preferred SIMs", 14, null));
        for (String job : new String[] {"Calls", "Messages", "Mobile data"}) {
            LinearLayout row = column();
            row.setPadding(0, dp(12), 0, dp(12));
            row.addView(text(job, 18, null));
            row.addView(text("SIM 1", 14, null));
            list.addView(row);
        }
        Switch data = new Switch(this);
        data.setOnClickListener(v -> Log.i("SimPage", "WRONG data switching"));
        list.addView(row(text("Data switching and backup calling", 18, null), data, "WRONG data page"));
        ScrollView page = new ScrollView(this);
        page.addView(list);
        setContentView(page);
    }

    private View sim(int slot, String name, String network) {
        LinearLayout names = column();
        names.addView(text(name, 18, "simName"));
        names.addView(text(network, 14, "plmn"));
        Switch toggle = new Switch(this);
        toggle.setId(id("switch_widget"));
        toggle.setChecked(ON[slot]);
        toggle.setOnClickListener(v -> ask(slot));
        switches[slot] = toggle;
        return row(names, toggle, "WRONG details of SIM " + (slot + 1));
    }

    private void ask(int slot) {
        // The switch only moves once the question is answered.
        switches[slot].setChecked(ON[slot]);
        String todo = ON[slot] ? "off" : "on";
        new AlertDialog.Builder(this)
            .setTitle("Turn " + todo + " SIM " + (slot + 1) + "?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Turn " + todo, (dialog, which) -> change(slot, todo))
            .show();
    }

    private void change(int slot, String todo) {
        Log.i("SimPage", "SIM " + (slot + 1) + " " + todo);
        // With this setting the SIM never changes, to see what the app does then. The other one below
        // is how long a change takes.
        if (Settings.Global.getInt(getContentResolver(), "sim_page_stubborn", 0) == 1) return;
        for (Switch s : switches) s.setEnabled(false);
        switches[slot].postDelayed(() -> {
            ON[slot] = !ON[slot];
            switches[slot].setChecked(ON[slot]);
            for (Switch s : switches) s.setEnabled(true);
        }, 1000L * Settings.Global.getInt(getContentResolver(), "sim_page_seconds", 3));
    }

    private View row(View left, View right, String whenOpened) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(16), 0, dp(16));
        row.setOnClickListener(v -> Log.i("SimPage", whenOpened));
        row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(right);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView text(String text, int size, String id) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        if (id != null) view.setId(id(id));
        return view;
    }

    private int id(String name) {
        return getResources().getIdentifier(name, "id", getPackageName());
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
