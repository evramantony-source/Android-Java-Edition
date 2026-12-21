package net.minecraft.client;

/** Test double of the game's OptionInstance (1.19+): a value with a range; out-of-range values are ignored, as the game does. */
public class OptionInstance<T> {
    private T value;
    private final T min, max;
    public int changes;

    public OptionInstance(T value, T min, T max) { this.value = value; this.min = min; this.max = max; }

    public T get() { return value; }

    public void set(T v) {
        @SuppressWarnings("unchecked") Comparable<T> c = (Comparable<T>) v;
        if (c.compareTo(min) < 0 || c.compareTo(max) > 0) return;
        value = v;
        changes++;
    }
}
