package com.example.couplecredit.featurehub;

import android.content.Context;
import android.content.SharedPreferences;

public final class SharedPreferencesLayoutStore implements LayoutStore {
    public static final String PREFS_FILE_NAME = "feature_space_layout_prefs";

    private final SharedPreferences preferences;

    public SharedPreferencesLayoutStore(Context context) {
        preferences = context.getApplicationContext().getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE);
    }

    @Override
    public String read(String key) {
        Object value = preferences.getAll().get(key);
        return value == null ? null : String.valueOf(value);
    }

    @Override
    public boolean write(String key, String value) {
        if (value == null) return remove(key);
        boolean committed = preferences.edit().putString(key, value).commit();
        return committed && value.equals(read(key));
    }

    @Override
    public boolean remove(String key) {
        boolean committed = preferences.edit().remove(key).commit();
        return committed && !preferences.contains(key);
    }
}
