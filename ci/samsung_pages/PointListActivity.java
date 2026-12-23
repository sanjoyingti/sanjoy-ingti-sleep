package com.samsung.android.app.telephonyui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Behaves like the page "Access Point Names" of a Galaxy S25 Ultra, as pictured in the guides of EE for
 * Android 15 and of Vodafone for Android 16.
 */
public class PointListActivity extends Activity {

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getIntent().getBooleanExtra("left", false)) Points.leaveQuiet();
        // Somebody has typed in the access point by hand, and Android has mixed it into Jio's own.
        if (getIntent().getBooleanExtra("swallowed", false)) {
            Points.reset(true);
            Points.ALL.get(0).fields.put("Name", "Quiet");
            Points.ALL.get(0).fields.put("APN type", "default,supl,ia,ims");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        show();
    }

    private void show() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (Points.Point point : Points.ALL) list.addView(row(point));
        ScrollView page = new ScrollView(this);
        page.setFitsSystemWindows(true);
        page.addView(list);
        setContentView(page);
    }

    private View row(Points.Point point) {
        boolean isNew = Points.isNew(this);
        View.OnClickListener select = v -> {
            Points.select(point);
            show();
        };
        View.OnClickListener open = v -> startActivity(
            new Intent(this, PointFormActivity.class).putExtra("index", Points.ALL.indexOf(point)));

        RadioButton button = new RadioButton(this);
        button.setChecked(point.on);
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(text(point.get("Name"), 18));
        names.addView(text(point.get("APN"), 14));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));
        row.addView(button);
        row.addView(names, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (isNew) {
            // The button is only a picture there, and the whole row selects.
            button.setClickable(false);
            row.setOnClickListener(select);
            ImageView gear = new ImageView(this);
            gear.setImageResource(android.R.drawable.ic_menu_preferences);
            gear.setContentDescription("Settings");
            gear.setPadding(dp(12), dp(12), dp(12), dp(12));
            gear.setOnClickListener(open);
            row.addView(gear);
        } else {
            button.setOnClickListener(select);
            names.setOnClickListener(open);
        }
        return row;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add("Add").setIcon(android.R.drawable.ic_menu_add).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add("Reset to default");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getTitle().equals("Add")) {
            Points.log("APN add");
            startActivity(new Intent(this, PointFormActivity.class));
        } else {
            new AlertDialog.Builder(this)
                .setMessage("Reset APN settings to default?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset", (dialog, which) -> {
                    Points.log("APN reset");
                    Points.reset(false);
                    show();
                })
                .show();
        }
        return true;
    }

    private TextView text(String text, int size) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        return view;
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
