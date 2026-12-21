package zz;

import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Test double of an obfuscated old game (1.16-style): Minecraft is zz.a, Options is zz.b with plain fields. */
public class a implements Executor {
    private static a C;
    public final b k = new b();
    private final LinkedBlockingQueue<Runnable> q = new LinkedBlockingQueue<Runnable>();
    public int resized;

    public static a C() { return C; }

    public void execute(Runnable r) { q.add(r); }

    /** resizeDisplay */
    public void a() { resized++; }

    public static void main(String[] args) throws Exception {
        Thread.currentThread().setName("Render thread");
        java.io.File stop = new java.io.File(args[0]);
        C = new a();
        long end = System.currentTimeMillis() + 60_000;
        while (!stop.exists() && System.currentTimeMillis() < end) {
            Runnable r = C.q.poll(50, TimeUnit.MILLISECONDS);
            if (r != null) r.run();
        }
    }
}
