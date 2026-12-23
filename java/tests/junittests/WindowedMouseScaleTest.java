// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Component;
import java.awt.Point;
import java.awt.Robot;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Test the position of the mouse events that a windowed browser forwards to Java listeners on a
// scaled display. The scale of the Java UI is set with sun.java2d.uiScale, which only works at
// startup, so each test uses its own JVM. These tests move the mouse.
@EnabledOnOs(OS.WINDOWS)
class WindowedMouseScaleTest {
    private static final String RESULT_PREFIX = "RESULT ";
    private static final long TIMEOUT_SECONDS = 60;

    @TempDir
    Path tempDir_;

    // Control.
    @Test
    void positionMatchesWithoutScaling() throws Exception {
        assertEquals("scale 1.0 screen matches, point matches", runChild("1"));
    }

    @Test
    void positionMatchesAtScale150() throws Exception {
        assertEquals("scale 1.5 screen matches, point matches", runChild("1.5"));
    }

    private String runChild(String scale) throws Exception {
        String[] command = {Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dsun.java2d.uiScale=" + scale,
                "-Djava.library.path=" + System.getProperty("java.library.path"), "-cp",
                location(CefApp.class) + File.pathSeparator + location(WindowedMouseScaleTest.class)
                        + File.pathSeparator + location(Test.class),
                Child.class.getName(), tempDir_.toString()};

        File output = tempDir_.resolve("output.txt").toFile();
        Process process = new ProcessBuilder(command)
                                  .redirectErrorStream(true)
                                  .redirectOutput(output)
                                  .start();
        boolean exited = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        process.destroyForcibly().waitFor();

        String text = new String(Files.readAllBytes(output.toPath()));
        assertTrue(exited, "child timed out: " + text);
        for (String line : text.split("\\R")) {
            if (line.startsWith(RESULT_PREFIX)) return line.substring(RESULT_PREFIX.length());
        }
        return "no result, exit code " + process.exitValue() + ": " + text;
    }

    private static String location(Class<?> cls) throws Exception {
        return Paths.get(cls.getProtectionDomain().getCodeSource().getLocation().toURI())
                .toString();
    }

    static class Child {
        private static final String URL = "https://jcef.test/mouse-scale.html";

        private static final class Frame extends TestFrame {
            final CompletableFuture<Void> loaded = new CompletableFuture<>();

            void open() {
                addResource(URL, "<html><body></body></html>", "text/html");
                createBrowser(URL, false);
                setLocation(150, 100);
                setAlwaysOnTop(true);
                toFront();
            }

            @Override
            public void onLoadingStateChange(CefBrowser browser, boolean isLoading,
                    boolean canGoBack, boolean canGoForward) {
                if (!isLoading) loaded.complete(null);
            }

            Component component() {
                return browser_.getUIComponent();
            }
        }

        private static boolean near(Point a, Point b) {
            return Math.abs(a.x - b.x) <= 2 && Math.abs(a.y - b.y) <= 2;
        }

        public static void main(String[] args) throws Exception {
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = false;
            settings.root_cache_path = Paths.get(args[0]).resolve("cache").toString();
            CefApp.getInstance(settings);

            AtomicReference<Frame> created = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                Frame frame = new Frame();
                frame.open();
                created.set(frame);
            });
            Frame frame = created.get();
            frame.loaded.get(10, TimeUnit.SECONDS);
            Thread.sleep(1000);

            // The last event that a listener saw: {screen position, point}.
            AtomicReference<Point[]> last = new AtomicReference<>();
            Point target = new Point();
            Point inRoot = new Point();
            SwingUtilities.invokeAndWait(() -> {
                Component component = frame.component();
                component.addMouseMotionListener(new MouseMotionAdapter() {
                    @Override
                    public void mouseMoved(MouseEvent event) {
                        last.set(new Point[] {event.getLocationOnScreen(), event.getPoint()});
                    }
                });
                target.setLocation(component.getLocationOnScreen());
                target.translate(component.getWidth() / 3, component.getHeight() / 3);
                // The events are relative to the root window.
                inRoot.setLocation(target);
                SwingUtilities.convertPointFromScreen(inRoot, frame);
            });

            Robot robot = new Robot();
            robot.mouseMove(target.x - 20, target.y - 20);
            Thread.sleep(300);
            robot.mouseMove(target.x, target.y);
            Thread.sleep(1000);

            Point[] seen = last.get();
            double scale = frame.getGraphicsConfiguration().getDefaultTransform().getScaleX();
            String result = "scale " + scale + " no mouse event";
            if (seen != null) {
                result = "scale " + scale + " screen "
                        + (near(seen[0], target) ? "matches"
                                                 : "is " + text(seen[0]) + " not " + text(target))
                        + ", point "
                        + (near(seen[1], inRoot) ? "matches"
                                                 : "is " + text(seen[1]) + " not " + text(inRoot));
            }
            System.out.println(RESULT_PREFIX + result);

            // The result is all that is needed. End the JVM without shutting CEF down.
            System.out.flush();
            Runtime.getRuntime().halt(0);
        }

        private static String text(Point p) {
            return p.x + "," + p.y;
        }
    }
}
