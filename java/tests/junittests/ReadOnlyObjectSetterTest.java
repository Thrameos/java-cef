// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jogamp.common.GlueGenVersion;
import com.jogamp.opengl.GLProfile;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefCommandLine;
import org.cef.callback.CefDragData;
import org.cef.handler.CefAppHandlerAdapter;
import org.cef.handler.CefDragHandler;
import org.cef.handler.CefLoadHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.awt.Point;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDragEvent;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

// Changing the read-only drag data or command line that CEF passes to a handler must
// not end the process.
class ReadOnlyObjectSetterTest {
    @Test
    void changeDragData() throws Exception {
        assertTrue(runChild("drag-change").contains("RESULT returned"), "The process ended");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS) // A second start waits 20 seconds there and gets no answer.
    void changeCommandLine() throws Exception {
        assertTrue(runChild("relaunch-change").contains("RESULT returned"), "The process ended");
    }

    // Controls: only read the objects.
    @Test
    void readDragData() throws Exception {
        assertTrue(runChild("drag-read").contains("RESULT returned"), "The process ended");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS) // A second start waits 20 seconds there and gets no answer.
    void readCommandLine() throws Exception {
        assertTrue(runChild("relaunch-read").contains("RESULT returned"), "The process ended");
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
                "-Djava.library.path=" + System.getProperty("java.library.path"),
                "--add-exports=java.desktop/sun.awt=ALL-UNNAMED",
                "-XX:ErrorFile=" + dir.resolve("hs_err.log"), "-cp",
                location(CefApp.class) + File.pathSeparator + location(Child.class)
                        + File.pathSeparator + location(GlueGenVersion.class) + File.pathSeparator
                        + location(GLProfile.class),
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
            boolean change = args[0].endsWith("change");
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefApp.addAppHandler(new CefAppHandlerAdapter(null) {
                @Override
                public boolean onAlreadyRunningAppRelaunch(
                        CefCommandLine commandLine, String currentDirectory) {
                    if (change) commandLine.appendSwitch("added");
                    System.out.println("has the switch: " + commandLine.hasSwitch("added"));
                    finish("returned");
                    return true;
                }
            });
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = true;
            settings.root_cache_path = args[1];
            CefApp.getInstance(settings);
            openBrowser(() -> {
                if (args[0].startsWith("drag"))
                    drag(change);
                else if (args[0].startsWith("relaunch"))
                    relaunch(args[1]);
            });
        }

        private static CefBrowser browser_;

        private static void openBrowser(Runnable onLoaded) throws Exception {
            CefClient client = CefApp.getInstance().createClient();
            client.addLoadHandler(new CefLoadHandlerAdapter() {
                @Override
                public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                    SwingUtilities.invokeLater(onLoaded);
                }
            });
            SwingUtilities.invokeAndWait(() -> {
                browser_ = client.createBrowser("data:text/html,test", true, false);
                JFrame window = new JFrame();
                window.add(browser_.getUIComponent());
                window.setSize(400, 300);
                window.setVisible(true);
            });
        }

        private static void drag(boolean change) {
            browser_.getClient().addDragHandler(new CefDragHandler() {
                @Override
                public boolean onDragEnter(CefBrowser browser, CefDragData dragData, int mask) {
                    if (change) dragData.setFragmentText("changed");
                    System.out.println("read-only: " + dragData.isReadOnly()
                            + ", text: " + dragData.getFragmentText());
                    finish("returned");
                    return false;
                }
            });
            DropTarget target = browser_.getUIComponent().getDropTarget();
            target.dragEnter(new DropTargetDragEvent(target.getDropTargetContext(),
                    new Point(50, 50), DnDConstants.ACTION_COPY, DnDConstants.ACTION_COPY) {
                @Override
                public Transferable getTransferable() {
                    return new StringSelection("dragged");
                }
            });
        }

        // Starts the same application again, with the same cache directory.
        private static void relaunch(String cache) {
            try {
                new ProcessBuilder(System.getProperty("java.home") + File.separator + "bin"
                                + File.separator + "java",
                        "--add-exports=java.desktop/sun.awt=ALL-UNNAMED",
                        "-Djava.library.path=" + System.getProperty("java.library.path"), "-cp",
                        System.getProperty("java.class.path"), Child.class.getName(), "second",
                        cache)
                        .redirectErrorStream(true)
                        .redirectOutput(new File(cache, "second.txt"))
                        .start();
            } catch (Exception e) {
                e.printStackTrace();
            }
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
