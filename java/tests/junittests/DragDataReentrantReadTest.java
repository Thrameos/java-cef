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
import org.cef.callback.CefDragData;
import org.cef.callback.CefNative;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefRenderHandler;
import org.junit.jupiter.api.Test;

import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

// The stream passed to CefDragData.getFileContents() may read the same drag data.
class DragDataReentrantReadTest {
    @Test
    void readInsideWrite() throws Exception {
        assertTrue(runChild("inside").contains("RESULT read"), "getFileContents() did not return");
    }

    // Control: read the file name before the call.
    @Test
    void readBeforeWrite() throws Exception {
        assertTrue(runChild("before").contains("RESULT read"), "getFileContents() did not return");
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
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = true;
            settings.root_cache_path = args[1];
            CefApp.getInstance(settings);
            run(args[0]);
        }

        // A page that is one large image. The image data is a 1x1 GIF.
        private static final String PAGE = "data:text/html,<body style='margin:0'>"
                + "<img style='width:300px;height:200px' src='data:image/gif;base64,"
                + "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7'>";

        private static void run(String mode) throws Exception {
            startImageDrag(dragData -> {
                String name = dragData.getFileName();
                System.out.println("file name: " + name);
                CountDownLatch written = new CountDownLatch(1);
                int size = dragData.getFileContents(new OutputStream() {
                    @Override
                    public void write(int b) {}

                    @Override
                    public void write(byte[] data) {
                        System.out.println("writing " + data.length + " bytes");
                        System.out.flush();
                        if (mode.equals("inside"))
                            System.out.println("file name: " + dragData.getFileName());
                        written.countDown();
                    }
                });
                System.out.println("size: " + size);
                if (written.getCount() == 0) finish("read");
            });
        }

        // Drags the image of the page. |onStart| gets the drag data.
        private static void startImageDrag(Consumer<CefDragData> onStart) throws Exception {
            CefClient client = CefApp.getInstance().createClient();
            CountDownLatch loaded = new CountDownLatch(1);
            client.addLoadHandler(new CefLoadHandlerAdapter() {
                @Override
                public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                    loaded.countDown();
                }
            });
            client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
                @Override
                public void onAfterCreated(CefBrowser browser) {
                    // Put a wrapper in place of the browser, to see startDragging().
                    if (!Proxy.isProxyClass(browser.getClass()))
                        client.onAfterCreated(wrapBrowser(browser, onStart));
                }
            });
            Component[] view = {null};
            SwingUtilities.invokeAndWait(() -> {
                view[0] = client.createBrowser(PAGE, true, false).getUIComponent();
                JFrame window = new JFrame();
                window.add(view[0]);
                window.setSize(400, 300);
                window.setVisible(true);
            });
            loaded.await();
            // The page can miss the first events, so repeat the gesture.
            for (;;) {
                sendMouse(view[0], MouseEvent.MOUSE_PRESSED, 50);
                for (int x = 55; x < 200; x += 5) {
                    sendMouse(view[0], MouseEvent.MOUSE_DRAGGED, x);
                    Thread.sleep(10);
                }
                sendMouse(view[0], MouseEvent.MOUSE_RELEASED, 200);
            }
        }

        private static void sendMouse(Component view, int id, int x) throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                view.dispatchEvent(new MouseEvent(view, id, System.currentTimeMillis(),
                        id == MouseEvent.MOUSE_RELEASED ? 0 : InputEvent.BUTTON1_DOWN_MASK, x, 50,
                        1, false, MouseEvent.BUTTON1));
            });
        }

        private static CefBrowser wrapBrowser(CefBrowser browser, Consumer<CefDragData> onStart) {
            // Native code also calls getScreenInfo() on the browser object.
            Class<?>[] types = {CefBrowser.class, CefRenderHandler.class, CefNative.class};
            Object handler = wrap(types, browser.getRenderHandler(), "startDragging", args -> {
                onStart.accept((CefDragData) args[1]);
                return false;
            });
            return (CefBrowser) wrap(types, browser, "getRenderHandler", args -> handler);
        }

        // Returns |target| with one method replaced.
        private static Object wrap(Class<?>[] types, Object target, String method,
                Function<Object[], Object> replacement) {
            return Proxy.newProxyInstance(
                    Child.class.getClassLoader(), types, (proxy, called, args) -> {
                        if (called.getName().equals(method)) return replacement.apply(args);
                        try {
                            return called.invoke(target, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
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
