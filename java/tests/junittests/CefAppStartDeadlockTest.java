// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefApp.CefAppState;
import org.cef.CefSettings;
import org.cef.handler.CefAppHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.awt.AWTEvent;
import java.awt.EventQueue;
import java.awt.Toolkit;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

// Starting CefApp on one thread while the event dispatch thread (EDT) also uses
// it must not deadlock.
@DisabledOnOs(OS.MAC) // The child JVM would need the app bundle.
class CefAppStartDeadlockTest {
    @Test
    void getInstanceWhileEdtCallsGetInstance() throws Exception {
        assertTrue(runChild("getInstance").contains("RESULT done"), "getInstance() hung");
    }

    @Test
    void createClientWhileEdtCallsCreateClient() throws Exception {
        assertTrue(runChild("createClient").contains("RESULT done"), "createClient() hung");
    }

    @Test
    void createClientWhileEdtCallsDispose() throws Exception {
        String output = runChild("dispose");
        assertTrue(output.contains("createClient threw java.lang.IllegalStateException"),
                "createClient() returned a client after dispose()");
        assertTrue(output.contains("RESULT terminated"), "CefApp did not terminate");
    }

    // dispose() on another thread, as early as the locks allow, must not shut CEF down
    // before it is initialized.
    @Test
    void disposeWhileCreateClientStarts() throws Exception {
        assertTrue(runChild("early").contains("RESULT terminated"), "CefApp did not terminate");
    }

    // An interrupt must neither get lost nor give the caller a CefApp that is not ready.
    @Test
    void getInstanceWhileInterrupted() throws Exception {
        String output = runChild("interrupted");
        assertTrue(output.contains("interrupted=true"), "getInstance() lost the interrupt");
        assertTrue(output.contains("RESULT done"), "getInstance() returned too early");
    }

    // An application handler that runs during initialization can use CefApp.
    @Test
    void createClientWhileHandlerCallsCreateClient() throws Exception {
        String output = runChild("handler");
        assertTrue(output.contains("handler created a client"), "handler got no client");
        assertTrue(output.contains("RESULT done"), "createClient() hung");
    }

    // The start fails with an exception, because the library path is not valid.
    @Test
    void createClientAfterFailedStart() throws Exception {
        assertTrue(runChild("badPath").contains("RESULT threw state=INITIALIZATION_FAILED"),
                "createClient() did not report the failed start");
    }

    // CefApp.startup() loads the library, except on Windows.
    @Test
    @DisabledOnOs({OS.MAC, OS.WINDOWS})
    void getInstanceWithoutStartup() throws Exception {
        assertTrue(runChild("noStartup").contains("RESULT threw java.lang.UnsatisfiedLinkError"),
                "getInstance() did not report the missing library");
    }

    // The same start sequence with an EDT that is busy but does not use CefApp.
    @Test
    void startWhileEdtIsBusy() throws Exception {
        assertTrue(runChild("busy").contains("RESULT done"), "CefApp did not start");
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
            if (!child.waitFor(60, TimeUnit.SECONDS)) System.out.println("Child did not exit");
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
        System.out.println(text.replace('\0', '?')); // Keep the log readable.
        return text;
    }

    // Child process entry point. CefApp is a per-process singleton, so each
    // scenario needs its own JVM.
    public static class Child {
        private static final CountDownLatch terminated_ = new CountDownLatch(1);

        public static void main(String[] args) throws Exception {
            String mode = args[0];
            startWatchdog();
            if (mode.equals("noStartup")) {
                try {
                    CefApp.getInstance();
                } catch (UnsatisfiedLinkError e) {
                    finish("threw " + e);
                }
                finish("no error");
            }
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefApp.addAppHandler(new CefAppHandlerAdapter(null) {
                @Override
                public void stateHasChanged(CefAppState state) {
                    if (state == CefAppState.TERMINATED) terminated_.countDown();
                }

                @Override
                public void onContextInitialized() {
                    if (!mode.equals("handler")) return;
                    CefApp.getInstance().createClient();
                    System.out.println("handler created a client");
                }
            });
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = true;
            settings.root_cache_path = args[1];
            if (mode.equals("createClient")) {
                CefApp app = CefApp.getInstance(settings);
                CountDownLatch done = occupyEdt(() -> app.createClient());
                app.createClient();
                done.await();
            } else if (mode.equals("dispose")) {
                CefApp app = CefApp.getInstance(settings);
                occupyEdt(() -> app.dispose());
                try {
                    app.createClient();
                } catch (IllegalStateException e) {
                    System.out.println("createClient threw " + e);
                }
                terminated_.await();
                finish("terminated");
            } else if (mode.equals("early")) {
                CefApp app = CefApp.getInstance(settings);
                Toolkit.getDefaultToolkit().getSystemEventQueue().push(new DisposingQueue(app));
                try {
                    app.createClient();
                } catch (IllegalStateException e) {
                    System.out.println("createClient threw " + e);
                }
                terminated_.await();
                finish("terminated");
            } else if (mode.equals("interrupted")) {
                CountDownLatch done = occupyEdt(() -> {});
                Thread.currentThread().interrupt();
                CefApp app = CefApp.getInstance(settings);
                System.out.println("interrupted=" + Thread.interrupted());
                if (done.getCount() > 0) finish("EDT still busy");
                app.createClient();
            } else if (mode.equals("handler")) {
                CefApp.getInstance(settings).createClient();
            } else if (mode.equals("badPath")) {
                CefApp app = CefApp.getInstance(settings);
                System.setProperty("java.library.path", "\0");
                try {
                    app.createClient();
                } catch (IllegalStateException e) {
                    finish("threw state=" + CefApp.getState());
                }
                finish("no exception state=" + CefApp.getState());
            } else {
                boolean busy = mode.equals("busy");
                CountDownLatch done = occupyEdt(() -> {
                    if (!busy) CefApp.getInstance();
                });
                CefApp app = CefApp.getInstance(settings);
                done.await();
                if (busy) {
                    done = occupyEdt(() -> {});
                    app.createClient();
                    done.await();
                }
            }
            finish("done");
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

        // Starts a thread that calls dispose() when createClient() on the current thread
        // queues its first task. Holds back later tasks until dispose() has returned,
        // unless it can't return because the current thread holds the lock.
        private static class DisposingQueue extends EventQueue {
            private final CefApp app_;
            private final Thread creator_ = Thread.currentThread();
            private final Thread disposer_;

            DisposingQueue(CefApp app) {
                app_ = app;
                disposer_ = new Thread(app::dispose);
            }

            @Override
            public void postEvent(AWTEvent event) {
                if (Thread.currentThread() == creator_ && CefApp.getState() != CefAppState.NEW) {
                    if (disposer_.getState() == Thread.State.NEW) disposer_.start();
                    while (disposer_.isAlive() && !Thread.holdsLock(app_)) Thread.yield();
                }
                super.postEvent(event);
            }
        }

        // Runs |action| on the EDT once the calling thread waits for the EDT.
        private static CountDownLatch occupyEdt(Runnable action) throws Exception {
            Thread caller = Thread.currentThread();
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(1);
            SwingUtilities.invokeLater(() -> {
                started.countDown();
                // Give up after 5 seconds, in case the caller never needs the EDT.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!isWaitingInCefApp(caller) && System.nanoTime() < deadline) Thread.yield();
                action.run();
                done.countDown();
            });
            started.await();
            return done;
        }

        private static boolean isWaitingInCefApp(Thread thread) {
            if (thread.getState() != Thread.State.WAITING) return false;
            for (StackTraceElement frame : thread.getStackTrace())
                if (frame.getClassName().equals(CefApp.class.getName())) return true;
            return false;
        }
    }
}
