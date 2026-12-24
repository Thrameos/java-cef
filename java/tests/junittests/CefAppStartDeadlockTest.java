// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefApp.CefAppState;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.SystemBootstrap;
import org.cef.handler.CefAppHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.awt.AWTEvent;
import java.awt.DefaultKeyboardFocusManager;
import java.awt.EventQueue;
import java.awt.KeyboardFocusManager;
import java.awt.SecondaryLoop;
import java.awt.Toolkit;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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
        String output = runChild("early");
        assertTrue(output.contains("RESULT terminated"), "CefApp did not terminate");
        // CefApp prints this if CEF was running.
        assertTrue(output.contains("shutdown on"), "CefApp terminated before CEF started");
    }

    // dispose() on another thread while an application handler runs a nested event loop
    // must wait with the shutdown until initialization is over.
    @Test
    void disposeInNestedEventLoop() throws Exception {
        String output = runChild("nested");
        assertTrue(output.contains("nested loop left"), "handler did not finish");
        assertTrue(output.contains("RESULT terminated"), "CefApp did not terminate");
        assertTrue(output.contains("shutdown on"), "CefApp terminated before CEF started");
    }

    // An application must not see the states in another order than they had.
    @Test
    void disposeWhileInitializedIsReported() throws Exception {
        assertTrue(runChild("order").contains(
                           "states [NEW, INITIALIZING, INITIALIZED, SHUTTING_DOWN, TERMINATED]"),
                "wrong order of states");
    }

    // The EDT interrupts a thread in getInstance() and waits until the call has returned.
    // The interrupt must not get lost, and must not end the next createClient() as well.
    @Test
    void getInstanceInterruptedByEdt() throws Exception {
        String output = runChild("interrupted");
        assertTrue(output.contains("version=null interrupted=true"),
                "getInstance() lost the interrupt or waited for the EDT");
        assertTrue(output.contains("state=INITIALIZED interrupted=true"),
                "createClient() did not wait or lost the interrupt");
        assertTrue(output.contains("RESULT done"), "getInstance() hung");
    }

    // The EDT creates a client before it got to the first step of the start.
    @Test
    void createClientOnEdtAfterInterrupt() throws Exception {
        assertTrue(runChild("interruptedEdt").contains("RESULT done"), "createClient() failed");
    }

    @Test
    void createClientOnEdtInitializes() throws Exception {
        assertTrue(runChild("edt").contains("RESULT INITIALIZED"), "CefApp is not initialized");
    }

    @Test
    void secondCreateClientWaits() throws Exception {
        assertTrue(runChild("second").contains("RESULT INITIALIZED"),
                "createClient() did not wait for the start on another thread");
    }

    @Test
    void getInstanceOnTwoThreadsCreatesOne() throws Exception {
        assertTrue(runChild("oneInstance").contains("RESULT same"), "there are two instances");
    }

    @Test
    void createClientWhileDisposing() throws Exception {
        assertTrue(runChild("addClient").contains("RESULT client disposed"),
                "dispose() missed the new client");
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

    @Test
    void createClientAfterError() throws Exception {
        assertTrue(runChild("error").contains("RESULT threw state=INITIALIZATION_FAILED"),
                "createClient() did not report the failed start");
    }

    // CefApp.startup() loads the library, except on Windows. An application can call it
    // late and try again.
    @Test
    @DisabledOnOs({OS.MAC, OS.WINDOWS})
    void getInstanceBeforeStartup() throws Exception {
        assertStartsLate(runChild("lateStartup"));
    }

    @Test
    @DisabledOnOs({OS.MAC, OS.WINDOWS})
    void getInstanceBeforeStartupOnEdt() throws Exception {
        assertStartsLate(runChild("lateStartupEdt"));
    }

    private static void assertStartsLate(String output) {
        assertTrue(output.contains("getInstance threw java.lang.UnsatisfiedLinkError"),
                "getInstance() did not report the missing library");
        assertTrue(output.contains("RESULT INITIALIZED"), "CefApp did not start later");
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
        private static final List<CefAppState> states_ = new CopyOnWriteArrayList<>();

        public static void main(String[] args) throws Exception {
            String mode = args[0];
            startWatchdog();
            if (mode.equals("lateStartup")) failToStart();
            if (mode.equals("lateStartupEdt")) SwingUtilities.invokeAndWait(Child::failToStart);
            Thread main = Thread.currentThread();
            if (mode.equals("oneInstance")) {
                CompletableFuture<CefApp> other = new CompletableFuture<>();
                CefApp.startup(new String[0]);
                // Start AWT, so that no thread has to wait for that in the constructor.
                SwingUtilities.invokeAndWait(() -> {});
                AtomicBoolean started = new AtomicBoolean();
                // The constructor of CefApp calls this.
                SystemBootstrap.setLoader(name -> {
                    if (!started.getAndSet(true))
                        startAndWaitUntilStuck(() -> other.complete(CefApp.getInstance()));
                    System.loadLibrary(name);
                });
                finish(CefApp.getInstance() == other.get() ? "same" : "different");
            }
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefApp.addAppHandler(new CefAppHandlerAdapter(null) {
                @Override
                public void stateHasChanged(CefAppState state) {
                    states_.add(state);
                    if (state == CefAppState.TERMINATED) terminated_.countDown();
                }

                @Override
                public void onContextInitialized() {
                    if (mode.equals("nested")) {
                        SecondaryLoop loop = Toolkit.getDefaultToolkit()
                                                     .getSystemEventQueue()
                                                     .createSecondaryLoop();
                        new Thread(() -> {
                            CefApp.getInstance().dispose();
                            // Runs after the shutdown that dispose() has queued.
                            SwingUtilities.invokeLater(loop::exit);
                        }).start();
                        loop.enter();
                        System.out.println("nested loop left");
                    }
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
            } else if (mode.equals("nested")) {
                createClientAndTerminate(CefApp.getInstance(settings));
            } else if (mode.equals("order")) {
                CefApp app = CefApp.getInstance(settings);
                Toolkit.getDefaultToolkit().getSystemEventQueue().push(new EventQueue() {
                    private boolean disposed_ = false;

                    // Dispose CefApp just before the EDT queues the report of INITIALIZED.
                    @Override
                    public void postEvent(AWTEvent event) {
                        if (!disposed_ && SwingUtilities.isEventDispatchThread()
                                && CefApp.getState() == CefAppState.INITIALIZED) {
                            disposed_ = true;
                            startAndWaitUntilStuck(app::dispose);
                        }
                        super.postEvent(event);
                    }
                });
                createClientAndTerminate(app);
            } else if (mode.startsWith("interrupted")) {
                CompletableFuture<CefApp> returned = new CompletableFuture<>();
                occupyEdt(() -> {
                    main.interrupt();
                    CefApp app = returned.join();
                    if (mode.equals("interruptedEdt")) app.createClient();
                });
                CefApp app = CefApp.getInstance(settings);
                System.out.println(
                        "version=" + app.getVersion() + " interrupted=" + Thread.interrupted());
                // Must not wait either.
                CefApp.getInstance();
                main.interrupt();
                returned.complete(app);
                app.createClient();
                System.out.println(
                        "state=" + CefApp.getState() + " interrupted=" + Thread.interrupted());
            } else if (mode.equals("edt")) {
                CefApp app = CefApp.getInstance(settings);
                SwingUtilities.invokeAndWait(() -> {
                    app.createClient();
                    finish("" + CefApp.getState());
                });
            } else if (mode.equals("second")) {
                CefApp app = CefApp.getInstance(settings);
                CountDownLatch release = new CountDownLatch(1);
                SwingUtilities.invokeLater(() -> await(release));
                startAndWaitUntilStuck(app::createClient);
                CompletableFuture<CefAppState> state = new CompletableFuture<>();
                startAndWaitUntilStuck(() -> {
                    app.createClient();
                    state.complete(CefApp.getState());
                });
                release.countDown();
                finish("" + state.get());
            } else if (mode.equals("addClient")) {
                CefApp app = CefApp.getInstance(settings);
                app.createClient().dispose();
                AtomicBoolean started = new AtomicBoolean();
                KeyboardFocusManager.setCurrentKeyboardFocusManager(
                        new DefaultKeyboardFocusManager() {
                            // The constructor of CefClient calls this.
                            @Override
                            public void addPropertyChangeListener(PropertyChangeListener listener) {
                                super.addPropertyChangeListener(listener);
                                if (Thread.currentThread() == main && !started.getAndSet(true))
                                    startAndWaitUntilStuck(app::dispose);
                            }
                        });
                CefClient client = app.createClient();
                terminated_.await();
                try {
                    client.createBrowser("about:blank", true, false);
                } catch (IllegalStateException e) {
                    finish("client disposed");
                }
                finish("client not disposed");
            } else if (mode.startsWith("lateStartup")) {
                CefApp.getInstance(settings).createClient();
                finish("" + CefApp.getState());
            } else if (mode.equals("handler")) {
                CefApp.getInstance(settings).createClient();
            } else if (mode.equals("badPath") || mode.equals("error")) {
                CefApp app = CefApp.getInstance(settings);
                if (mode.equals("badPath")) {
                    System.setProperty("java.library.path", "\0");
                } else {
                    PrintStream out = System.out;
                    System.setOut(new PrintStream(out, true) {
                        @Override
                        public void println(String text) {
                            if (text.startsWith("initialize on")) throw new Error("test");
                            super.println(text);
                        }
                    });
                }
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

        private static void failToStart() {
            try {
                CefApp.getInstance();
            } catch (UnsatisfiedLinkError e) {
                System.out.println("getInstance threw " + e);
            }
        }

        private static void createClientAndTerminate(CefApp app) throws Exception {
            try {
                app.createClient();
            } catch (IllegalStateException e) {
                System.out.println("createClient threw " + e);
            }
            terminated_.await();
            System.out.println("states " + states_);
            finish("terminated");
        }

        private static void await(CountDownLatch latch) {
            try {
                latch.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        // Runs |action| on a new thread. Returns when it has ended or waits in CefApp.
        private static void startAndWaitUntilStuck(Runnable action) {
            Thread thread = new Thread(action);
            thread.start();
            while (thread.isAlive() && !isWaitingInCefApp(thread)) Thread.yield();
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
            Thread.State state = thread.getState();
            if (state != Thread.State.WAITING && state != Thread.State.BLOCKED) return false;
            for (StackTraceElement frame : thread.getStackTrace())
                if (frame.getClassName().equals(CefApp.class.getName())) return true;
            return false;
        }
    }
}
