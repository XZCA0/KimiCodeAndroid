package com.kimicode.mobile;

import android.content.Context;
import android.content.SharedPreferences;

/** 轻量设置存储 */
public final class Prefs {
    private static final String NAME = "kimicode_prefs";

    public static final String AUTO_UPDATE = "auto_update";
    public static final String AUTOSTART = "autostart";
    public static final String PLUGIN_MANIFEST = "plugin_manifest";
    public static final String APK_URL = "apk_url";
    public static final String INSTALLED_PLUGINS = "installed_plugins";
    public static final String TOKEN = "token";
    public static final String PORT = "port";
    public static final String LAST_UPDATE_CHECK = "last_update_check";
    public static final String WAKE_LOCK = "wake_lock";

    public static final String DEFAULT_MANIFEST =
            "https://raw.githubusercontent.com/kimicode-mobile/plugins/main/plugins.json";

    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean getBool(Context c, String key, boolean def) {
        return sp(c).getBoolean(key, def);
    }

    public static void setBool(Context c, String key, boolean value) {
        sp(c).edit().putBoolean(key, value).apply();
    }

    public static String getStr(Context c, String key, String def) {
        return sp(c).getString(key, def);
    }

    public static void setStr(Context c, String key, String value) {
        sp(c).edit().putString(key, value).apply();
    }

    public static long getLong(Context c, String key, long def) {
        return sp(c).getLong(key, def);
    }

    public static void setLong(Context c, String key, long value) {
        sp(c).edit().putLong(key, value).apply();
    }
}
