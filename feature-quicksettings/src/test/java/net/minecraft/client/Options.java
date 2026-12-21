package net.minecraft.client;

import java.io.File;
import java.io.FileWriter;

/** Test double of the game's Options with 1.19+ accessors. */
public class Options {
    private final OptionInstance<Integer> renderDistance = new OptionInstance<Integer>(12, 2, 32);
    private final OptionInstance<Integer> simulationDistance = new OptionInstance<Integer>(12, 5, 32);
    private final OptionInstance<Integer> framerateLimit = new OptionInstance<Integer>(120, 10, 260);
    private final OptionInstance<Integer> guiScale = new OptionInstance<Integer>(0, 0, 4);
    private final OptionInstance<Double> sensitivity = new OptionInstance<Double>(0.5, 0.0, 1.0);

    public OptionInstance<Integer> renderDistance() { return renderDistance; }
    public OptionInstance<Integer> simulationDistance() { return simulationDistance; }
    public OptionInstance<Integer> framerateLimit() { return framerateLimit; }
    public OptionInstance<Integer> guiScale() { return guiScale; }
    public OptionInstance<Double> sensitivity() { return sensitivity; }

    /** Writes the values where the test can see them, on the thread that called it. */
    public void save() {
        try {
            FileWriter w = new FileWriter(new File(System.getProperty("fake.out"), "saved.txt"));
            w.write("renderDistance:" + renderDistance.get() + "\nguiScale:" + guiScale.get() + "\nsensitivity:" + sensitivity.get()
                + "\nthread:" + Thread.currentThread().getName() + "\n");
            w.close();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
