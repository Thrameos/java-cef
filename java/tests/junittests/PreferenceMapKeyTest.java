// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefSettings;
import org.cef.browser.CefRequestContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

// setPreference() must return an error for a map or list that it cannot convert.
@DisabledOnOs(OS.MAC) // The child JVM would need the app bundle.
class PreferenceMapKeyTest {
    @Test
    void longKey() throws Exception {
        assertTrue(runChild("long").contains("key: rejected"), "The key was not rejected");
    }

    @Test
    void doubleKey() throws Exception {
        assertTrue(runChild("double").contains("key: rejected"), "The key was not rejected");
    }

    // Control: the same call with a string key.
    @Test
    void stringKey() throws Exception {
        assertTrue(runChild("string").contains("key: stored {key=value}"), "The map was not set");
    }

    @Test
    void otherContents() throws Exception {
        String output = runChild("contents");
        assertTrue(output.contains("RESULT survived"), "The JVM crashed");
        assertTrue(output.contains("supported: stored {a=[true, 1, 2.5, text, {b=c}]}"));
        assertTrue(output.contains("null values: stored {a=null, b=[1, null]}"));
        assertTrue(output.contains("100 levels: stored {a=["));
        for (String name : Arrays.asList("null key", "empty key", "Long in map", "Long in list",
                     "101 levels", "map in itself", "list in itself", "entrySet() throws",
                     "entrySet() returns null", "null entry", "getKey() throws",
                     "getValue() throws", "toArray() throws", "toArray() returns null")) {
            assertTrue(output.contains("\n" + name + ": rejected"), name + " was not rejected");
        }
    }

    // Runs |mode| in a child JVM, which ends by itself, and returns its output.
    private static String runChild(String mode) throws Exception {
        Path dir = Files.createTempDirectory("jcef");
        try {
            return runChild(dir, mode);
        } finally {
            delete(dir);
        }
    }

    private static String runChild(Path dir, String mode) throws Exception {
        File output = dir.resolve("output.txt").toFile();
        Process child = startChild(dir, mode, output);
        try {
            if (!child.waitFor(60, TimeUnit.SECONDS))
                System.out.println("Child did not exit");
            else
                System.out.println("exit code " + child.exitValue());
            File crash = dir.resolve("hs_err.log").toFile();
            if (crash.exists()) {
                // The start of the file has the crash location and stacks.
                String text = new String(Files.readAllBytes(crash.toPath()));
                System.out.println(text.split("siginfo:")[0]);
            }
            return read(output);
        } finally {
            child.destroyForcibly();
        }
    }

    // CEF helper processes can still write to |dir| for a moment.
    private static void delete(Path dir) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!deleteTree(dir.toFile()) && System.nanoTime() < deadline) Thread.sleep(50);
    }

    private static boolean deleteTree(File file) {
        File[] children = Files.isSymbolicLink(file.toPath()) ? null : file.listFiles();
        if (children != null)
            for (File child : children) deleteTree(child);
        return file.delete();
    }

    private static Process startChild(Path dir, String mode, File output) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
                "--add-exports=java.desktop/sun.awt=ALL-UNNAMED",
                "-Djava.library.path=" + System.getProperty("java.library.path"),
                "-XX:ErrorFile=" + dir.resolve("hs_err.log"), "-cp",
                location(CefApp.class) + File.pathSeparator + location(Child.class),
                Child.class.getName(), mode, dir.resolve("cache").toString());
        // Use a file, not a pipe: CEF helper processes inherit the stream.
        return builder.redirectErrorStream(true).redirectOutput(output).start();
    }

    private static String location(Class<?> cls) throws Exception {
        return new File(cls.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
    }

    private static String read(File output) throws Exception {
        String text = new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8);
        System.out.println(text);
        return text;
    }

    // Child process entry point. CefApp is a per-process singleton, so each
    // scenario needs its own JVM.
    public static class Child {
        public static void main(String[] args) throws Exception {
            startWatchdog();
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = true;
            settings.root_cache_path = args[1];
            CefApp.getInstance(settings);
            run(args[0]);
        }

        private static void run(String mode) throws Exception {
            CefApp.getInstance().createClient();
            // On Linux the EDT is the CEF UI thread, which setPreference() needs.
            SwingUtilities.invokeAndWait(() -> {
                if (mode.equals("contents")) {
                    setContents();
                    return;
                }
                Object key = "key";
                if (mode.equals("long")) key = System.currentTimeMillis();
                if (mode.equals("double")) key = 1.5;
                set("key", Collections.singletonMap(key, "value"));
            });
            finish("survived");
        }

        private static void setContents() {
            set("supported",
                    mapOf("a",
                            Arrays.asList(
                                    true, 1, 2.5, "text", Collections.singletonMap("b", "c"))));
            Map<Object, Object> nulls = mapOf("a", null);
            nulls.put("b", Arrays.asList(1, null));
            set("null values", nulls);
            Object nested = "end";
            for (int i = 0; i < 99; i++) nested = Collections.singletonList(nested);
            set("100 levels", mapOf("a", nested));
            set("101 levels", mapOf("a", Collections.singletonList(nested)));

            set("null key", mapOf(null, "value"));
            set("empty key", mapOf("", "value"));
            set("Long in map", mapOf("a", 1L));
            set("Long in list", mapOf("a", Arrays.asList(1L)));
            Map<Object, Object> map = new HashMap<>();
            map.put("a", map);
            set("map in itself", map);
            List<Object> list = new ArrayList<>();
            list.add(list);
            set("list in itself", mapOf("a", list));

            set("entrySet() throws", mapWithEntries(() -> { throw new IllegalStateException(); }));
            set("entrySet() returns null", mapWithEntries(() -> null));
            set("null entry", mapWithEntries(() -> Collections.singleton(null)));
            set("getKey() throws", mapWithEntries(() -> Collections.singleton(new Entry(true))));
            set("getValue() throws", mapWithEntries(() -> Collections.singleton(new Entry(false))));
            set("toArray() throws", mapOf("a", new ArrayList<Object>() {
                @Override
                public Object[] toArray() {
                    throw new ConcurrentModificationException();
                }
            }));
            set("toArray() returns null", mapOf("a", new ArrayList<Object>() {
                @Override
                public Object[] toArray() {
                    return null;
                }
            }));
        }

        private static Map<Object, Object> mapOf(Object key, Object value) {
            Map<Object, Object> map = new HashMap<>();
            map.put(key, value);
            return map;
        }

        private static Map<Object, Object> mapWithEntries(
                Supplier<Set<Map.Entry<Object, Object>>> entries) {
            return new AbstractMap<Object, Object>() {
                @Override
                public Set<Map.Entry<Object, Object>> entrySet() {
                    return entries.get();
                }
            };
        }

        private static class Entry extends AbstractMap.SimpleEntry<Object, Object> {
            private final boolean keyThrows_;

            Entry(boolean keyThrows) {
                super("a", "value");
                keyThrows_ = keyThrows;
            }

            @Override
            public Object getKey() {
                if (keyThrows_) throw new IllegalStateException();
                return super.getKey();
            }

            @Override
            public Object getValue() {
                if (!keyThrows_) throw new IllegalStateException();
                return super.getValue();
            }
        }

        // Sets a dictionary preference and prints what became of |value|.
        private static void set(String name, Map<?, ?> value) {
            CefRequestContext context = CefRequestContext.getGlobalContext();
            // The specific preference doesn't matter.
            String preference = findDictionary(context, context.getAllPreferences(true), "");
            String error = context.setPreference(preference, value);
            String result = "failed: " + error;
            if (error == null)
                result = "stored " + context.getPreference(preference);
            else if (error.startsWith("value cannot be converted"))
                result = "rejected";
            System.out.println("\n" + name + ": " + result);
        }

        @SuppressWarnings("unchecked")
        private static String findDictionary(
                CefRequestContext context, Map<String, Object> map, String prefix) {
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                if (!(entry.getValue() instanceof Map)) continue;
                String name = prefix + entry.getKey();
                if (context.getPreference(name) instanceof Map && context.canSetPreference(name))
                    return name;
                name = findDictionary(context, (Map<String, Object>) entry.getValue(), name + ".");
                if (name != null) return name;
            }
            return null;
        }

        private static void finish(String result) {
            System.out.println("RESULT " + result);
            System.out.flush();
            Runtime.getRuntime().halt(0);
        }

        // Ends a child that hangs, after showing which locks its threads hold.
        private static void startWatchdog() {
            Thread watchdog = new Thread(() -> {
                try {
                    Thread.sleep(20000);
                } catch (InterruptedException e) {
                    return;
                }
                System.out.println("HANG state=" + CefApp.getState());
                ThreadMXBean threads = ManagementFactory.getThreadMXBean();
                System.out.println(
                        "deadlocked=" + Arrays.toString(threads.findDeadlockedThreads()));
                for (ThreadInfo info : threads.dumpAllThreads(true, true)) print(info);
                System.out.flush();
                Runtime.getRuntime().halt(3);
            }, "watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
        }

        private static void print(ThreadInfo info) {
            StringBuilder text = new StringBuilder();
            text.append('"').append(info.getThreadName()).append("\" id=");
            text.append(info.getThreadId()).append(' ').append(info.getThreadState());
            if (info.getLockName() != null) {
                text.append(" waiting for ").append(info.getLockName());
                text.append(" held by \"").append(info.getLockOwnerName()).append('"');
            }
            StackTraceElement[] stack = info.getStackTrace();
            for (int i = 0; i < stack.length; i++) {
                text.append("\n    at ").append(stack[i]);
                for (MonitorInfo monitor : info.getLockedMonitors())
                    if (monitor.getLockedStackDepth() == i)
                        text.append("\n    - locked ").append(monitor);
            }
            // Leave out JVM and AWT service threads.
            if (info.getThreadId() == Thread.currentThread().getId()) return;
            if (text.indexOf("org.cef.") >= 0 || text.indexOf("junittests") >= 0
                    || info.getThreadName().startsWith("AWT-EventQueue"))
                System.out.println(text);
        }
    }
}
