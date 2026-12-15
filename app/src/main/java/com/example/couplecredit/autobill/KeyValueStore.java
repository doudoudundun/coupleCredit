package com.example.couplecredit.autobill;

/**
 * 键值存储抽象接口，隔离 Android {@code SharedPreferences}，
 * 使 {@link AutoBillLocalStore} 的纯逻辑可在 JVM 单测中用内存 Map 实现测试。
 */
public interface KeyValueStore {

    String getString(String key, String defaultValue);

    void putString(String key, String value);

    boolean getBoolean(String key, boolean defaultValue);

    void putBoolean(String key, boolean value);

    void remove(String key);
}
