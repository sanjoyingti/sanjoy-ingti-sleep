package com.samsung.android.app.telephonyui;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The access points of the virtual Jio SIM, as the two pages for them share them. */
class Points {

    static class Point {
        final Map<String, String> fields = new LinkedHashMap<>();
        boolean on;

        String get(String field) {
            String value = fields.get(field);
            return value == null ? "" : value;
        }
    }

    static final List<Point> ALL = new ArrayList<>();

    static {
        reset(true);
    }

    static void reset(boolean on) {
        ALL.clear();
        Point jio = new Point();
        jio.fields.put("Name", "Jio 4G");
        jio.fields.put("APN", "jionet");
        jio.fields.put("MCC", "405");
        jio.fields.put("MNC", "857");
        jio.fields.put("APN type", "default,supl,ia");
        jio.fields.put("APN protocol", "IPv4/IPv6");
        jio.on = on;
        ALL.add(jio);
    }

    static void select(Point point) {
        for (Point other : ALL) other.on = other == point;
        log("APN select " + point.get("Name"));
    }

    static void log(String text) {
        Log.i("SimPage", text);
    }

    /** On Android 16 the pages look different: every entry has a gear, and the form has buttons below it. */
    static boolean isNew(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), "points_look", 16) >= 16;
    }

    /** What version 1.2 of the app has left behind. */
    static void leaveQuiet() {
        reset(false);
        Point quiet = new Point();
        quiet.fields.putAll(ALL.get(0).fields);
        quiet.fields.put("Name", "Quiet");
        quiet.fields.put("MMSC", "http://quiet");
        quiet.fields.put("APN type", "default,supl,ims");
        quiet.on = true;
        ALL.add(quiet);
    }
}
