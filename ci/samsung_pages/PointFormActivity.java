package com.samsung.android.app.telephonyui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.os.Bundle;
import android.preference.EditTextPreference;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Behaves like the page "Edit access point" of a Galaxy S25 Ultra. It is made of the same parts as the
 * real one: Android's own preferences with their questions.
 */
@SuppressWarnings("deprecation")
public class PointFormActivity extends Activity {

    private static final List<String> TEXTS = Arrays.asList(
        "Name", "APN", "Proxy", "Port", "Username", "Password", "Server", "MMSC", "MMS proxy", "MMS port", "MCC", "MNC");

    /** What the app has any business to change. */
    private static final List<String> OURS =
        Arrays.asList("Name", "APN", "MMSC", "MCC", "MNC", "APN type", "APN protocol");

    private static final String[] PROTOCOLS = {"IPv4", "IPv6", "IPv4/IPv6"};

    final Map<String, String> fields = new LinkedHashMap<>();
    private Points.Point point;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(null);
        setTitle("Edit access point");
        int index = getIntent().getIntExtra("index", -1);
        point = index < 0 ? null : Points.ALL.get(index);
        if (point != null) {
            fields.putAll(point.fields);
        } else {
            fields.put("MCC", "405");
            fields.put("MNC", "857");
            fields.put("APN protocol", "IPv4");
        }

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setFitsSystemWindows(true);
        FrameLayout form = new FrameLayout(this);
        form.setId(View.generateViewId());
        page.addView(form, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        if (Points.isNew(this)) {
            LinearLayout buttons = new LinearLayout(this);
            buttons.addView(button("Cancel", () -> Points.log("WRONG cancel")));
            if (point != null) buttons.addView(button("Delete", this::delete));
            buttons.addView(button("Save", this::save));
            page.addView(buttons);
        }
        setContentView(page);
        getFragmentManager().beginTransaction().replace(form.getId(), (Fragment) new Form()).commit();
    }

    /** The rows of the form. */
    public static class Form extends PreferenceFragment {
        @Override
        public void onCreate(Bundle state) {
            super.onCreate(state);
            PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(getActivity());
            for (String field : TEXTS) screen.addPreference(text(field));
            screen.addPreference(choices("Authentication type", "None", "PAP", "CHAP", "PAP or CHAP"));
            screen.addPreference(text("APN type"));
            screen.addPreference(choices("APN protocol", PROTOCOLS));
            screen.addPreference(choices("APN roaming protocol", PROTOCOLS));
            screen.addPreference(text("Bearer"));
            screen.addPreference(text("Mobile virtual network operator type"));
            setPreferenceScreen(screen);
        }

        private Map<String, String> fields() {
            return ((PointFormActivity) getActivity()).fields;
        }

        private Preference text(String field) {
            EditTextPreference row = new EditTextPreference(getActivity());
            row.setText(fields().get(field));
            return ready(row, field);
        }

        private Preference choices(String field, String... choices) {
            ListPreference row = new ListPreference(getActivity());
            row.setEntries(choices);
            row.setEntryValues(choices);
            row.setValue(fields().get(field));
            return ready(row, field);
        }

        private Preference ready(android.preference.DialogPreference row, String field) {
            row.setPersistent(false);
            row.setTitle(field);
            row.setDialogTitle(field);
            row.setSummary(shown(fields().get(field)));
            row.setOnPreferenceClickListener(p -> {
                if (!OURS.contains(field)) Points.log("WRONG " + field);
                return false;
            });
            row.setOnPreferenceChangeListener((p, value) -> {
                fields().put(field, value.toString());
                p.setSummary(shown(value.toString()));
                return true;
            });
            return row;
        }

        private String shown(String value) {
            return value == null || value.isEmpty() ? "Not set" : value;
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (Points.isNew(this)) return false;
        if (point != null) menu.add("Delete APN");
        menu.add("Save");
        menu.add("Discard");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getTitle().toString()) {
            case "Save": save(); break;
            case "Delete APN": delete(); break;
            default: Points.log("WRONG " + item.getTitle());
        }
        return true;
    }

    private void save() {
        String mcc = fields.get("MCC");
        if (Points.refuses(this)) {
            say("Carrier does not allow adding APNs of type ims.");
        } else if (fields.get("Name") == null || fields.get("APN") == null || mcc == null || mcc.length() != 3) {
            say("Name, APN and MCC must be filled in.");
        } else {
            if (point == null) {
                point = new Points.Point();
                Points.ALL.add(point);
            }
            point.fields.clear();
            point.fields.putAll(fields);
            Points.log("APN save " + fields);
            finish();
        }
    }

    private void delete() {
        Points.log("APN delete " + point.get("Name"));
        Points.ALL.remove(point);
        finish();
    }

    private void say(String text) {
        new AlertDialog.Builder(this).setTitle("Attention").setMessage(text).setPositiveButton("OK", null).show();
    }

    private View button(String text, Runnable action) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextSize(17);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(Math.round(48 * getResources().getDisplayMetrics().density));
        button.setOnClickListener(v -> action.run());
        button.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return button;
    }
}
