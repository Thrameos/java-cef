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
import org.cef.handler.CefAppHandlerAdapter;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

// The default context menu of an off-screen browser must open at the mouse on scaled
// displays too. The scale is fixed when AWT starts, so each test needs its own JVM.
class OsrMenuScaleTest {
    // Control
    @Test
    void menuIsAtMouseWithoutScale() throws Exception {
        checkMenu(runChild(1));
    }

    @Test
    void menuIsAtMouseAtDoubleScale() throws Exception {
        checkMenu(runChild(2));
    }

    private static void checkMenu(String output) {
        Matcher match = Pattern.compile("RESULT menu (\\d+) (\\d+)").matcher(output);
        assertTrue(match.find(), "The menu was not found");
        Point menu = new Point(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)));
        assertTrue(menu.distance(200, 160) < 10, "The menu is not at 200,160 but at " + menu);
    }

    // Runs the child with a display scale of |scale| and returns its output.
    private static String runChild(int scale) throws Exception {
        Path dir = Files.createTempDirectory("jcef");
        File output = dir.resolve("output.txt").toFile();
        ProcessBuilder builder = new ProcessBuilder(
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
                "-Dsun.java2d.uiScale=" + scale,
                "-Djava.library.path=" + System.getProperty("java.library.path"), "-cp",
                location(CefApp.class) + File.pathSeparator + location(Child.class)
                        + File.pathSeparator + location(GlueGenVersion.class) + File.pathSeparator
                        + location(GLProfile.class) + File.pathSeparator
                        + location(Assertions.class),
                Child.class.getName(), String.valueOf(scale), dir.resolve("cache").toString());
        // Makes Mesa hide that it is a software renderer, so that JCEF draws the page with a
        // texture as on other machines.
        builder.environment().put("force_gl_renderer", "Test renderer");
        // Use a file, not a pipe: CEF helper processes inherit the stream.
        Process child = builder.redirectErrorStream(true).redirectOutput(output).start();
        try {
            assertTrue(child.waitFor(60, TimeUnit.SECONDS), "The child did not exit");
            String text = new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8);
            System.out.println(text);
            return text;
        } finally {
            child.destroyForcibly();
            delete(dir.toFile());
        }
    }

    // CEF helper processes can still write to |file| for a moment.
    private static void delete(File file) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!deleteTree(file) && System.nanoTime() < deadline) Thread.sleep(50);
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

    // Child process entry point.
    public static class Child {
        private static final String PAGE = "data:text/html,<body style='background:lime'>";

        public static void main(String[] args) throws Exception {
            int scale = Integer.parseInt(args[0]);
            startWatchdog();
            Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
                error.printStackTrace();
                finish("exception");
            });
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            // CEF does not know the scale that was given to Java.
            CefApp.addAppHandler(new CefAppHandlerAdapter(
                    new String[] {"--force-device-scale-factor=" + scale}) {});
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = true;
            settings.root_cache_path = args[1];
            CefClient client = CefApp.getInstance(settings).createClient();
            AtomicReference<CefBrowser> browser = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                browser.set(client.createBrowser(PAGE, true, false));
                // At the corner of the screen, the position of the window does not matter.
                JFrame window = new JFrame();
                window.setUndecorated(true);
                window.add(browser.get().getUIComponent());
                window.setBounds(0, 0, 600, 450);
                window.setVisible(true);
                window.toFront();
            });
            Component component = browser.get().getUIComponent();
            Robot robot = new Robot();
            // Wait until the whole page is green.
            while (findMenu(robot, component) != null) robot.delay(50);
            SwingUtilities.invokeAndWait(() -> {
                System.out.println("component at " + component.getLocationOnScreen());
                browser.get().setFocus(true);
                rightClick(component, 200, 160);
            });
            Point menu;
            while ((menu = findMenu(robot, component)) == null) robot.delay(50);
            finish("menu " + menu.x + " " + menu.y);
        }

        // Returns the corner of the area that is not green, or null.
        private static Point findMenu(Robot robot, Component component) throws Exception {
            Rectangle area = new Rectangle();
            SwingUtilities.invokeAndWait(
                    ()
                            -> area.setBounds(new Rectangle(
                                    component.getLocationOnScreen(), component.getSize())));
            BufferedImage image = robot.createScreenCapture(area);
            Point corner = new Point(area.width, area.height);
            int count = 0;
            // A window border can cover the edge.
            for (int y = 5; y < area.height - 5; y++) {
                for (int x = 5; x < area.width - 5; x++) {
                    if (image.getRGB(x, y) == Color.GREEN.getRGB()) continue;
                    count++;
                    corner.setLocation(Math.min(corner.x, x), Math.min(corner.y, y));
                }
            }
            return count < 1000 ? null : corner;
        }

        private static void rightClick(Component component, int x, int y) {
            MouseEvent pressed =
                    new MouseEvent(component, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                            InputEvent.BUTTON3_DOWN_MASK, x, y, 1, true, MouseEvent.BUTTON3);
            MouseEvent released = new MouseEvent(component, MouseEvent.MOUSE_RELEASED,
                    System.currentTimeMillis(), 0, x, y, 1, true, MouseEvent.BUTTON3);
            for (MouseListener listener : component.getMouseListeners()) {
                listener.mousePressed(pressed);
                listener.mouseReleased(released);
            }
        }

        private static void finish(String result) {
            System.out.println("RESULT " + result);
            System.out.flush();
            Runtime.getRuntime().halt(0);
        }

        // Ends a child that hangs.
        private static void startWatchdog() {
            Thread watchdog = new Thread(() -> {
                try {
                    Thread.sleep(40000);
                } catch (InterruptedException e) {
                    return;
                }
                finish("timeout");
            });
            watchdog.setDaemon(true);
            watchdog.start();
        }
    }
}
