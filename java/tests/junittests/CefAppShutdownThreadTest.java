// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefApp.CefAppState;
import org.cef.CefSettings;
import org.cef.handler.CefAppHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

// CEF must be shut down on the thread that initialized it. Java ends an idle event dispatch
// thread (EDT) after a second if no window is open, and creates a new one for the next event.
@DisabledOnOs(OS.MAC) // The child JVM would need the app bundle.
class CefAppShutdownThreadTest {
    @Test
    void disposeAfterIdleWindowed() throws Exception {
        assertShutDown("idle", "windowed");
    }

    @Test
    void disposeAfterIdleOffscreen() throws Exception {
        assertShutDown("idle", "offscreen");
    }

    // getInstance() uses the EDT already, a long time before CEF starts.
    @Test
    void createClientAfterIdleWindowed() throws Exception {
        assertShutDown("lateStart", "windowed");
    }

    @Test
    void createClientAfterIdleOffscreen() throws Exception {
        assertShutDown("lateStart", "offscreen");
    }

    // For a while only a window keeps the application running. When it is closed a thread
    // that was started in the meantime does.
    @Test
    void disposeAfterWindowClosed() throws Exception {
        assertShutDown("window", "windowed");
    }

    // main() ends while the EDT is still busy with the start.
    @Test
    void disposeAfterStartOnEdt() throws Exception {
        assertShutDown("startOnEdt", "windowed");
    }

    // Java exits when only the EDT is left, also if the application doesn't call dispose().
    @Test
    void exitWithoutDispose() throws Exception {
        assertExits(runChild("noDispose", "windowed"));
    }

    @Test
    void exitWithoutDisposeAfterGetInstance() throws Exception {
        assertExits(runChild("noStart", "windowed"));
        assertExits(runChild("noStart", "offscreen"));
    }

    private static void assertShutDown(String mode, String rendering) throws Exception {
        String output = runChild(mode, rendering);
        assertTrue(output.contains("RESULT terminated"), "CefApp did not terminate");
        assertTrue(output.contains("CEF running=false"), "CEF was not shut down");
        assertTrue(output.contains("same EDT=true"), "The EDT has changed");
        assertTrue(output.contains("EDT ended=true"), "CefApp still keeps the EDT");
        assertExits(output);
    }

    private static void assertExits(String output) {
        assertTrue(output.contains("main ends"), "The child failed");
        assertFalse(output.contains("Child did not exit"), "Java did not exit");
    }

    // Runs |mode| in a child JVM, which ends by itself, and returns its output.
    private static String runChild(String mode, String rendering) throws Exception {
        Path dir = Files.createTempDirectory("jcef");
        File output = dir.resolve("output.txt").toFile();
        ProcessBuilder builder = new ProcessBuilder(
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
                "--add-exports=java.desktop/sun.awt=ALL-UNNAMED",
                "-Djava.library.path=" + System.getProperty("java.library.path"),
                "-XX:ErrorFile=" + dir.resolve("hs_err.log"), "-cp",
                location(CefApp.class) + File.pathSeparator + location(Child.class),
                Child.class.getName(), mode, rendering, dir.resolve("cache").toString());
        // Use a file, not a pipe: CEF helper processes inherit the stream.
        Process child = builder.redirectErrorStream(true).redirectOutput(output).start();
        try {
            boolean exited = child.waitFor(30, TimeUnit.SECONDS);
            String text = new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8);
            text += exited ? "exit code " + child.exitValue() : "Child did not exit";
            System.out.println(text);
            return text;
        } finally {
            child.destroyForcibly();
            delete(dir);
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

    private static String location(Class<?> cls) throws Exception {
        return new File(cls.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
    }

    // Child process entry point. CefApp is a per-process singleton, so each
    // scenario needs its own JVM.
    public static class Child {
        private static final CountDownLatch terminated_ = new CountDownLatch(1);
        private static volatile Thread edt_;

        public static void main(String[] args) throws Exception {
            String mode = args[0];
            if (mode.equals("startOnEdt")) {
                SwingUtilities.invokeLater(() -> {
                    start(args).createClient();
                    sleep(1500);
                    new Thread(() -> disposeAndCheck()).start();
                });
            } else {
                CefApp app = start(args);
                if (mode.equals("lateStart")) waitForIdleEdt();
                if (!mode.equals("noStart")) app.createClient();
                if (mode.equals("window")) SwingUtilities.invokeLater(() -> openWindow());
                if (mode.equals("idle") || mode.equals("lateStart")) disposeAndCheck();
            }
            System.out.println("main ends");
        }

        private static CefApp start(String[] args) {
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefApp.addAppHandler(new CefAppHandlerAdapter(null) {
                @Override
                public void stateHasChanged(CefAppState state) {
                    if (state == CefAppState.NEW) edt_ = Thread.currentThread();
                    if (state == CefAppState.TERMINATED) terminated_.countDown();
                }
            });
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = args[1].equals("offscreen");
            settings.root_cache_path = args[2];
            return CefApp.getInstance(settings);
        }

        private static void openWindow() {
            JFrame frame = new JFrame();
            frame.setSize(200, 100);
            frame.setVisible(true);
            Timer timer = new Timer(2000, event -> {
                new Thread(() -> disposeAndCheck()).start();
                frame.dispose();
            });
            timer.setRepeats(false);
            timer.start();
        }

        private static void sleep(long millis) {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        // Java ends an idle EDT within this time.
        private static void waitForIdleEdt() {
            sleep(4000);
        }

        private static void disposeAndCheck() {
            waitForIdleEdt();
            long processes = countProcesses();
            CefApp.getInstance().dispose();
            try {
                terminated_.await();
                System.out.println("RESULT terminated");
                SwingUtilities.invokeAndWait(
                        () -> System.out.println("same EDT=" + (Thread.currentThread() == edt_)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            // The shutdown ends CEF's network process, for example. On Linux some helper
            // processes stay until Java exits.
            for (int i = 0; i < 50 && countProcesses() >= processes; i++) sleep(100);
            System.out.println("CEF running=" + (countProcesses() >= processes));
            waitForIdleEdt();
            System.out.println("EDT ended=" + !edt_.isAlive());
        }

        private static long countProcesses() {
            return ProcessHandle.current().descendants().count();
        }
    }
}
