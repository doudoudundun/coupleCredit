package com.example.couplecredit.autobill;

import android.content.SharedPreferences;

/** {@link KeyValueStore} 的 {@code SharedPreferences} 实现（Android 运行时使用）。 */
public final class SharedPreferencesKeyValueStore implements KeyValueStore {

    private final SharedPreferences prefs;

    public SharedPreferencesKeyValueStore(SharedPreferences prefs) {
        if (prefs == null) {
            throw new IllegalArgumentException("prefs 不能为空");
        }
        this.prefs = prefs;
    }

    @Override
    public String getString(String key, String defaultValue) {
        return prefs.getString(key, defaultValue);
    }

    @Override
    public void putString(String key, String value) {
        prefs.edit().putString(key, value).apply();
    }

    @Override
    public boolean getBoolean(String key, boolean defaultValue) {
        return prefs.getBoolean(key, defaultValue);
    }

    @Override
    public void putBoolean(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
    }

    @Override
    public void remove(String key) {
        prefs.edit().remove(key).apply();
    }
}
