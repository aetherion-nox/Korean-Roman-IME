package android.util;

import java.util.HashMap;
import java.util.Map;

public final class SparseArray<T> {
    private final Map<Integer, T> values = new HashMap<>();
    public T get(int key) { return values.get(key); }
    public void append(int key, T value) { put(key, value); }
    public void put(int key, T value) { values.put(key, value); }
}
