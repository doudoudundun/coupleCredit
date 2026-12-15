package com.example.couplecredit.featurehub;

public interface LayoutStore {
    String read(String key);
    boolean write(String key, String value);
    boolean remove(String key);
}
