/*
 * Verdant Launcher — in-game quick settings, the game side (GPL-3.0-or-later).
 *
 * A Java agent the launcher adds only while "Quick settings" is turned on. It lets the launcher's
 * in-game panel change a few video and mouse options while the game runs, through the game's own
 * option objects (so the game's own callbacks run: chunks reload, the window resizes, the frame
 * limit changes), and saves them with the game's own Options.save().
 *
 * Safety rules, because this runs inside the game:
 *  - premain only starts a daemon thread and returns; nothing here can stop the game starting.
 *  - It never loads a game class: it only looks at classes the game has already loaded
 *    (Instrumentation.getAllLoadedClasses), so mod loaders (Fabric's Knot, Forge/NeoForge's module
 *    layers, Mixin) see exactly the class loading they would without it.
 *  - It does nothing until the launcher asks (a command file appears), and every step catches
 *    Throwable; a failure is reported in state.properties and the launcher falls back to writing
 *    options.txt for the next launch.
 *  - Compiled for Java 8 bytecode with no Java 9+ API used directly, so it loads on every runtime.
 *
 * Protocol (files in the folder given as the agent argument):
 *  launcher → game: cmd-<seq>.properties   get=1 | set.<key>=<value> ... | save=1 | threads=1
 *  game → threads.txt                      what every Java thread is doing (threads=1), for a game that hangs
 *  game → launcher: state.properties       status, namespace, error, value.<key>, result.<key>, seq
 *  names.properties (written by the launcher): runtime names of the game's members for obfuscated
 *  versions, per namespace: ns.<namespace>.<logical key>=<owner class>|<member name>|<descriptor>.
 *  The "named" namespace (Mojang's names: Minecraft 26.x, NeoForge 1.20.5+, Forge 1.20.6+) is built in.
 */
package dev.verdant.bridge;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

public final class OptionsBridge implements Runnable {

    /** The options the panel can change; sensitivity is a double, the rest are ints. */
    static final String[] KEYS = {"renderDistance", "simulationDistance", "framerateLimit", "guiScale", "sensitivity"};

    static final String MC = "net/minecraft/client/Minecraft";
    static final String OPTIONS = "net/minecraft/client/Options";
    static final String OPTION_INSTANCE = "net/minecraft/client/OptionInstance";
    static final String WINDOW = "com/mojang/blaze3d/platform/Window";
    static final String LEVEL_RENDERER = "net/minecraft/client/renderer/LevelRenderer";

    /** Logical member keys, written with Mojang's names; the same list the launcher resolves. */
    static final String[] MEMBERS = {
        MC + ".getInstance()L" + MC + ";",
        MC + ".options:L" + OPTIONS + ";",
        MC + ".levelRenderer:L" + LEVEL_RENDERER + ";",
        MC + ".getWindow()L" + WINDOW + ";",
        MC + ".resizeDisplay()V",
        MC + ".resizeGui()V",
        OPTIONS + ".save()V",
        OPTIONS + ".renderDistance()L" + OPTION_INSTANCE + ";",
        OPTIONS + ".simulationDistance()L" + OPTION_INSTANCE + ";",
        OPTIONS + ".framerateLimit()L" + OPTION_INSTANCE + ";",
        OPTIONS + ".guiScale()L" + OPTION_INSTANCE + ";",
        OPTIONS + ".sensitivity()L" + OPTION_INSTANCE + ";",
        OPTIONS + ".renderDistance:I",
        OPTIONS + ".simulationDistance:I",
        OPTIONS + ".framerateLimit:I",
        OPTIONS + ".guiScale:I",
        OPTIONS + ".sensitivity:D",
        OPTION_INSTANCE + ".get()Ljava/lang/Object;",
        OPTION_INSTANCE + ".set(Ljava/lang/Object;)V",
        WINDOW + ".setFramerateLimit(I)V",
        LEVEL_RENDERER + ".allChanged()V",
    };

    private static volatile boolean started;

    private final File dir;
    private final Instrumentation inst;
    private Binding binding;
    private String error = "";
    private String namespace = "";
    private long seq;
    private final Map<String, String> results = new LinkedHashMap<String, String>();

    private OptionsBridge(File dir, Instrumentation inst) {
        this.dir = dir;
        this.inst = inst;
    }

    public static void premain(String args, Instrumentation inst) { start(args, inst); }

    public static void agentmain(String args, Instrumentation inst) { start(args, inst); }

    private static void start(String args, Instrumentation inst) {
        try {
            if (started || args == null || args.length() == 0 || inst == null) return;
            started = true;
            File dir = new File(args);
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            Thread t = new Thread(new OptionsBridge(dir, inst), "Verdant options bridge");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        } catch (Throwable ignored) {
            // Never let the bridge stop the game.
        }
    }

    public void run() {
        try {
            writeState("waiting");
        } catch (Throwable ignored) {
        }
        while (true) {
            try {
                Thread.sleep(300);
                File[] cmds = dir.listFiles();
                if (cmds == null) continue;
                List<File> pending = new ArrayList<File>();
                for (File f : cmds) if (f.getName().startsWith("cmd-") && f.getName().endsWith(".properties")) pending.add(f);
                if (pending.isEmpty()) continue;
                Collections.sort(pending, new Comparator<File>() {
                    public int compare(File a, File b) { return Long.compare(seqOf(a), seqOf(b)); }
                });
                for (File f : pending) {
                    Properties p = read(f);
                    f.delete();
                    handle(p, seqOf(f));
                }
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                error = describe(t);
                try { writeState("unsupported"); } catch (Throwable ignored) { }
            }
        }
    }

    private void writeThreads() throws Exception {
        StringBuilder b = new StringBuilder("Threads at ").append(System.currentTimeMillis()).append('\n');
        for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
            Thread t = e.getKey();
            b.append("\n\"").append(t.getName()).append("\" ").append(t.getState()).append(t.isDaemon() ? " daemon" : "").append('\n');
            for (StackTraceElement s : e.getValue()) b.append("    at ").append(s).append('\n');
        }
        File tmp = new File(dir, "threads.tmp");
        OutputStream o = new FileOutputStream(tmp);
        try { o.write(b.toString().getBytes("UTF-8")); } finally { o.close(); }
        File out = new File(dir, "threads.txt");
        out.delete();
        if (!tmp.renameTo(out)) throw new java.io.IOException("could not write threads.txt");
    }

    private static long seqOf(File f) {
        try {
            String n = f.getName();
            return Long.parseLong(n.substring(4, n.length() - ".properties".length()));
        } catch (Throwable t) {
            return 0;
        }
    }

    private void handle(Properties p, long cmdSeq) throws Exception {
        seq = cmdSeq;
        results.clear();
        if ("1".equals(p.getProperty("threads"))) { // works before the game's classes are loaded
            writeThreads();
            return;
        }
        Binding b = bind();
        if (b == null) {
            writeState(error.startsWith("game not ready") ? "waiting" : "unsupported");
            return;
        }
        final Map<String, String> sets = new TreeMap<String, String>();
        for (String k : p.stringPropertyNames()) if (k.startsWith("set.")) sets.put(k.substring(4), p.getProperty(k));
        final boolean save = "1".equals(p.getProperty("save")) || !sets.isEmpty();
        if (!sets.isEmpty() || save) {
            final Binding fb = b;
            boolean done = onGameThread(b, new Runnable() {
                public void run() {
                    for (Map.Entry<String, String> e : sets.entrySet()) {
                        try {
                            if (e.getKey().equals("shaders")) fb.shaders(Boolean.parseBoolean(e.getValue()));
                            else fb.set(e.getKey(), e.getValue());
                            results.put(e.getKey(), "ok");
                        } catch (Throwable t) {
                            results.put(e.getKey(), describe(t));
                        }
                    }
                    if (save) {
                        try { fb.save(); } catch (Throwable t) { results.put("save", describe(t)); }
                    }
                }
            });
            if (!done) results.put("thread", "the game thread didn't run the change within 5 seconds");
        }
        writeState("ready");
    }

    /** Runs [r] on the game's main thread (Minecraft is an Executor) and waits up to 5 s. */
    private boolean onGameThread(Binding b, final Runnable r) throws InterruptedException {
        if (!(b.minecraft instanceof Executor)) {
            results.put("thread", "the game has no main-thread executor");
            return false;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        ((Executor) b.minecraft).execute(new Runnable() {
            public void run() {
                try { r.run(); } finally { latch.countDown(); }
            }
        });
        return latch.await(5, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ names and binding

    /** Finds the game's Minecraft and Options objects in whichever namespace the runtime uses. */
    private Binding bind() {
        if (binding != null) return binding;
        List<Map<String, String[]>> spaces = new ArrayList<Map<String, String[]>>();
        List<String> ids = new ArrayList<String>();
        ids.add("named");
        spaces.add(named());
        Properties names = read(new File(dir, "names.properties"));
        for (String ns : new String[]{"srg", "intermediary", "official"}) {
            Map<String, String[]> m = new HashMap<String, String[]>();
            String prefix = "ns." + ns + ".";
            for (String k : names.stringPropertyNames()) {
                if (!k.startsWith(prefix)) continue;
                String[] v = names.getProperty(k).split("\\|", -1);
                if (v.length == 3) m.put(k.substring(prefix.length()), v);
            }
            if (!m.isEmpty()) { ids.add(ns); spaces.add(m); }
        }
        Set<String> wanted = new HashSet<String>();
        for (Map<String, String[]> m : spaces) for (String[] v : m.values()) wanted.add(v[0].replace('/', '.'));
        Map<String, List<Class<?>>> loaded = new HashMap<String, List<Class<?>>>();
        for (Class<?> c : inst.getAllLoadedClasses()) {
            String n = c.getName();
            if (!wanted.contains(n)) continue;
            List<Class<?>> l = loaded.get(n);
            if (l == null) loaded.put(n, l = new ArrayList<Class<?>>());
            l.add(c);
        }
        StringBuilder why = new StringBuilder();
        for (int i = 0; i < spaces.size(); i++) {
            try {
                Binding b = Binding.make(this, spaces.get(i), loaded);
                if (b == null) continue;
                namespace = ids.get(i);
                error = "";
                binding = b;
                return b;
            } catch (NotReady e) {
                error = "game not ready: " + e.getMessage();
                return null;
            } catch (Throwable t) {
                why.append(ids.get(i)).append(": ").append(describe(t)).append("; ");
            }
        }
        error = why.length() > 0 ? why.toString() : "the game's option classes weren't found (names for this version: " + (spaces.size() - 1) + " sets)";
        return null;
    }

    private static Map<String, String[]> named() {
        Map<String, String[]> m = new HashMap<String, String[]>();
        for (String key : MEMBERS) {
            int dot = key.lastIndexOf('.', firstOf(key, '(', ':'));
            String owner = key.substring(0, dot);
            String rest = key.substring(dot + 1);
            int split = firstOf(rest, '(', ':');
            String name = rest.substring(0, split);
            String desc = rest.charAt(split) == ':' ? rest.substring(split + 1) : rest.substring(split);
            m.put(key, new String[]{owner, name, desc});
        }
        return m;
    }

    private static int firstOf(String s, char a, char b) {
        int i = s.indexOf(a), j = s.indexOf(b);
        if (i < 0) return j;
        if (j < 0) return i;
        return Math.min(i, j);
    }

    static final class NotReady extends Exception {
        NotReady(String m) { super(m); }
    }

    /** The game's objects and the members used on them, for one namespace. */
    static final class Binding {
        Object minecraft;
        Object options;
        Map<String, Method> accessors = new HashMap<String, Method>();
        Map<String, Field> fields = new HashMap<String, Field>();
        Method get, set, save, resize, allChanged, getWindow, setFramerate;
        Field levelRenderer;

        static Binding make(OptionsBridge br, Map<String, String[]> ns, Map<String, List<Class<?>>> loaded) throws Exception {
            String[] gi = ns.get(MC + ".getInstance()L" + MC + ";");
            if (gi == null) return null;
            List<Class<?>> mcs = loaded.get(gi[0].replace('/', '.'));
            if (mcs == null) return null;
            Exception last = null;
            for (Class<?> mcClass : mcs) {
                try {
                    Binding b = new Binding();
                    Method getInstance = method(br, mcClass, gi[1], gi[2]);
                    if (getInstance == null || !Modifier.isStatic(getInstance.getModifiers())) throw new NoSuchMethodException("Minecraft.getInstance");
                    b.minecraft = getInstance.invoke(null);
                    if (b.minecraft == null) throw new NotReady("Minecraft isn't created yet");
                    Field opt = field(br, mcClass, ns.get(MC + ".options:L" + OPTIONS + ";"));
                    if (opt == null) throw new NoSuchFieldException("Minecraft.options");
                    b.options = opt.get(b.minecraft);
                    if (b.options == null) throw new NotReady("the options aren't loaded yet");
                    Class<?> oc = b.options.getClass();
                    for (String k : KEYS) {
                        String[] acc = ns.get(OPTIONS + "." + k + "()L" + OPTION_INSTANCE + ";");
                        Method m = acc == null ? null : method(br, oc, acc[1], acc[2]);
                        if (m != null) { b.accessors.put(k, m); continue; }
                        Field f = field(br, oc, ns.get(OPTIONS + "." + k + (k.equals("sensitivity") ? ":D" : ":I")));
                        if (f != null) b.fields.put(k, f);
                    }
                    if (b.accessors.isEmpty() && b.fields.isEmpty()) throw new NoSuchMethodException("none of the option members");
                    if (!b.accessors.isEmpty()) {
                        Object any = b.accessors.values().iterator().next().invoke(b.options);
                        String[] g = ns.get(OPTION_INSTANCE + ".get()Ljava/lang/Object;");
                        String[] s = ns.get(OPTION_INSTANCE + ".set(Ljava/lang/Object;)V");
                        b.get = g == null ? null : method(br, any.getClass(), g[1], g[2]);
                        b.set = s == null ? null : method(br, any.getClass(), s[1], s[2]);
                        if (b.get == null || b.set == null) throw new NoSuchMethodException("OptionInstance.get/set");
                    }
                    String[] sv = ns.get(OPTIONS + ".save()V");
                    b.save = sv == null ? null : method(br, oc, sv[1], sv[2]);
                    for (String r : new String[]{MC + ".resizeDisplay()V", MC + ".resizeGui()V"}) {
                        String[] rs = ns.get(r);
                        if (b.resize == null && rs != null) b.resize = method(br, mcClass, rs[1], rs[2]);
                    }
                    b.levelRenderer = field(br, mcClass, ns.get(MC + ".levelRenderer:L" + LEVEL_RENDERER + ";"));
                    if (b.levelRenderer != null) {
                        Object lr = b.levelRenderer.get(b.minecraft);
                        String[] ac = ns.get(LEVEL_RENDERER + ".allChanged()V");
                        if (lr != null && ac != null) b.allChanged = method(br, lr.getClass(), ac[1], ac[2]);
                    }
                    String[] gw = ns.get(MC + ".getWindow()L" + WINDOW + ";");
                    b.getWindow = gw == null ? null : method(br, mcClass, gw[1], gw[2]);
                    if (b.getWindow != null) {
                        Object w = b.getWindow.invoke(b.minecraft);
                        String[] sf = ns.get(WINDOW + ".setFramerateLimit(I)V");
                        if (w != null && sf != null) b.setFramerate = method(br, w.getClass(), sf[1], sf[2]);
                    }
                    return b;
                } catch (NotReady e) {
                    throw e;
                } catch (Exception e) {
                    last = e;
                }
            }
            if (last != null) throw last;
            return null;
        }

        Object value(String key) throws Exception {
            Method acc = accessors.get(key);
            if (acc != null) return get.invoke(acc.invoke(options));
            Field f = fields.get(key);
            return f == null ? null : f.get(options);
        }

        void set(String key, String raw) throws Exception {
            boolean dbl = key.equals("sensitivity");
            Object v = dbl ? (Object) Double.valueOf(raw) : (Object) Integer.valueOf(raw.trim());
            Method acc = accessors.get(key);
            if (acc != null) {
                Object oi = acc.invoke(options);
                set.invoke(oi, v);
                Object now = get.invoke(oi);
                if (!String.valueOf(now).equals(String.valueOf(v)) && !(dbl && Math.abs(((Number) now).doubleValue() - (Double) v) < 1e-6)) {
                    throw new IllegalArgumentException("the game kept " + now + " (" + raw + " is outside what it allows)");
                }
            } else {
                Field f = fields.get(key);
                if (f == null) throw new NoSuchFieldException(key + " isn't available in this version");
                if (dbl) f.setDouble(options, (Double) v); else f.setInt(options, (Integer) v);
                // Old versions keep plain fields; run what their video settings screen runs.
                if (key.equals("renderDistance") && allChanged != null) allChanged.invoke(levelRenderer.get(minecraft));
                if (key.equals("framerateLimit") && setFramerate != null) setFramerate.invoke(getWindow.invoke(minecraft), v);
            }
            if (key.equals("guiScale") && resize != null) resize.invoke(minecraft);
        }

        void save() throws Exception {
            if (save != null) save.invoke(options);
        }

        /** Turns Iris shaders on or off and reloads them, as Iris's own shader screen does. */
        void shaders(boolean on) throws Exception {
            Object cfg = irisConfig();
            if (cfg == null) throw new ClassNotFoundException("Iris isn't installed in this instance");
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApiConfig", true, minecraft.getClass().getClassLoader());
            api.getMethod("setShadersEnabledAndApply", boolean.class).invoke(cfg, on);
        }

        Boolean shadersOn() {
            try {
                Object cfg = irisConfig();
                if (cfg == null) return null;
                Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApiConfig", true, minecraft.getClass().getClassLoader());
                return (Boolean) api.getMethod("areShadersEnabled").invoke(cfg);
            } catch (Throwable t) {
                return null;
            }
        }

        /** Iris's public API (net.irisshaders.iris.api.v0), the same for Iris and Oculus; null without it. */
        Object irisConfig() {
            try {
                ClassLoader cl = minecraft.getClass().getClassLoader();
                Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi", true, cl);
                Object a = api.getMethod("getInstance").invoke(null);
                return api.getMethod("getConfig").invoke(a);
            } catch (Throwable t) {
                return null;
            }
        }
    }

    // ------------------------------------------------------------------ reflection helpers

    static Method method(OptionsBridge br, Class<?> c, String name, String desc) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getName().equals(name) && descriptor(m).equals(desc)) {
                    br.access(k);
                    try { m.setAccessible(true); } catch (Throwable ignored) { }
                    return m;
                }
            }
        }
        return null;
    }

    static Field field(OptionsBridge br, Class<?> c, String[] spec) {
        if (spec == null) return null;
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getName().equals(spec[1]) && type(f.getType()).equals(spec[2])) {
                    br.access(k);
                    try { f.setAccessible(true); } catch (Throwable ignored) { }
                    return f;
                }
            }
        }
        return null;
    }

    static String descriptor(Method m) {
        StringBuilder sb = new StringBuilder("(");
        for (Class<?> p : m.getParameterTypes()) sb.append(type(p));
        return sb.append(')').append(type(m.getReturnType())).toString();
    }

    static String type(Class<?> c) {
        if (c == void.class) return "V";
        if (c == int.class) return "I";
        if (c == double.class) return "D";
        if (c == boolean.class) return "Z";
        if (c == long.class) return "J";
        if (c == float.class) return "F";
        if (c == byte.class) return "B";
        if (c == char.class) return "C";
        if (c == short.class) return "S";
        if (c.isArray()) return c.getName().replace('.', '/');
        return "L" + c.getName().replace('.', '/') + ";";
    }

    private final Set<Object> opened = new HashSet<Object>();

    /**
     * Java 9+: a game in a named module (Forge/NeoForge module layers) may not be open to us;
     * open the package to this agent with Instrumentation.redefineModule. Reflection only, so the
     * agent still loads on Java 8.
     */
    void access(Class<?> c) {
        try {
            Method getModule = Class.class.getMethod("getModule");
            Object target = getModule.invoke(c);
            Class<?> moduleClass = Class.forName("java.lang.Module");
            if (!(Boolean) moduleClass.getMethod("isNamed").invoke(target)) return;
            String name = c.getName();
            String pkg = name.lastIndexOf('.') < 0 ? "" : name.substring(0, name.lastIndexOf('.'));
            if (!opened.add(target + "/" + pkg)) return;
            Object me = getModule.invoke(OptionsBridge.class);
            Map<String, Set<Object>> extra = Collections.singletonMap(pkg, Collections.singleton(me));
            Method redefine = Instrumentation.class.getMethod("redefineModule", moduleClass, Set.class, Map.class, Map.class, Set.class, Map.class);
            redefine.invoke(inst, target, Collections.emptySet(), extra, extra, Collections.emptySet(), Collections.emptyMap());
        } catch (Throwable ignored) {
            // Java 8, or the module can't be changed: plain reflection is tried anyway.
        }
    }

    // ------------------------------------------------------------------ files

    private void writeState(String status) throws Exception {
        Properties p = new Properties();
        p.setProperty("status", status);
        p.setProperty("namespace", namespace);
        p.setProperty("error", error);
        p.setProperty("seq", String.valueOf(seq));
        p.setProperty("time", String.valueOf(System.currentTimeMillis()));
        Binding b = binding;
        if (b != null) {
            for (String k : KEYS) {
                if (!b.accessors.containsKey(k) && !b.fields.containsKey(k)) continue;
                try {
                    Object v = b.value(k);
                    if (v != null) p.setProperty("value." + k, String.valueOf(v));
                } catch (Throwable t) {
                    p.setProperty("result." + k, describe(t));
                }
            }
        }
        if (b != null) {
            Boolean sh = b.shadersOn();
            p.setProperty("value.shaders", sh == null ? "unavailable" : String.valueOf(sh));
        }
        for (Map.Entry<String, String> e : results.entrySet()) p.setProperty("result." + e.getKey(), e.getValue());
        File tmp = new File(dir, "state.properties.tmp");
        OutputStream out = new FileOutputStream(tmp);
        try { p.store(out, "Verdant options bridge"); } finally { out.close(); }
        File target = new File(dir, "state.properties");
        if (!tmp.renameTo(target)) {
            target.delete();
            tmp.renameTo(target);
        }
    }

    private static Properties read(File f) {
        Properties p = new Properties();
        if (!f.isFile()) return p;
        try {
            InputStream in = new FileInputStream(f);
            try { p.load(in); } finally { in.close(); }
        } catch (Throwable ignored) {
        }
        return p;
    }

    static String describe(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        String m = c.getMessage();
        return c.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }

    /** For tests: the built-in Mojang-named members. */
    static List<String> namedKeys() { return Arrays.asList(MEMBERS); }
}
