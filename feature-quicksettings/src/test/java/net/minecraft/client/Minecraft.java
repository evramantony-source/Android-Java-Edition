package net.minecraft.client;

import java.io.File;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Test double of the game (Mojang names, like 26.x): a "Render thread" running queued tasks, as
 * Minecraft's own BlockableEventLoop does. Runs until the stop file appears.
 */
public class Minecraft implements Executor {
    private static Minecraft instance;
    public final Options options = new Options();
    private final LinkedBlockingQueue<Runnable> queue = new LinkedBlockingQueue<Runnable>();
    public int resizes;

    public static Minecraft getInstance() { return instance; }

    public void execute(Runnable r) { queue.add(r); }

    public void resizeDisplay() { resizes++; }

    public static void main(String[] args) throws Exception {
        Thread.currentThread().setName("Render thread");
        File stop = new File(args[0]);
        Thread.sleep(Long.parseLong(args.length > 1 ? args[1] : "0")); // the game takes a while to create Minecraft
        instance = new Minecraft();
        long end = System.currentTimeMillis() + 60_000;
        while (!stop.exists() && System.currentTimeMillis() < end) {
            Runnable r = instance.queue.poll(50, TimeUnit.MILLISECONDS);
            if (r != null) r.run();
        }
    }
}
