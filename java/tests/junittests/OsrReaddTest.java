// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jogamp.common.GlueGenVersion;
import com.jogamp.opengl.GLProfile;

import org.cef.CefApp;
import org.cef.browser.CefBrowser;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Color;
import java.awt.Component;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.SwingUtilities;

// An off-screen browser must be drawn again after its component was removed from the
// window and added back.
class OsrReaddTest {
    @Test
    void staticPageIsDrawnAgain() throws Exception {
        runChild("staticPageIsDrawnAgain");
    }

    // Control: the page changes after the component was added back.
    @Test
    void changedPageIsDrawnAgain() throws Exception {
        runChild("changedPageIsDrawnAgain");
    }

    // Runs a test of the Child class in its own JVM. Mesa is made to hide that it is a
    // software renderer, because JCEF does not use a texture with one.
    private static void runChild(String test) throws Exception {
        Path dir = Files.createTempDirectory("jcef");
        File output = dir.resolve("output.txt").toFile();
        ProcessBuilder builder = new ProcessBuilder(
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
                "-Djava.library.path=" + System.getProperty("java.library.path"),
                "-Djcef.test.root_cache_path=" + dir.resolve("cache"), "-jar",
                location(Assertions.class), "-cp",
                location(CefApp.class) + File.pathSeparator + location(Child.class)
                        + File.pathSeparator + location(GlueGenVersion.class) + File.pathSeparator
                        + location(GLProfile.class),
                "--disable-banner", "--include-classname=.*", "--select-method",
                Child.class.getName() + "#" + test);
        builder.environment().put("force_gl_renderer", "Test renderer");
        // Use a file, not a pipe: CEF helper processes inherit the stream.
        Process child = builder.redirectErrorStream(true).redirectOutput(output).start();
        try {
            assertTrue(child.waitFor(60, TimeUnit.SECONDS), "The child did not exit");
            String text = new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8);
            System.out.println(text);
            Matcher failure = Pattern.compile("(?m)^ *=> (.*)").matcher(text);
            assertFalse(failure.find(), () -> failure.group(1));
            assertTrue(text.contains(" 1 tests successful "), "The test did not run");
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

    @ExtendWith(TestSetupExtension.class)
    static class Child {
        private static final String TEST_URL = "https://osr-readd.test/";

        private static class PageFrame extends TestFrame {
            PageFrame() {
                addResource(TEST_URL, "<html><body style='background:#0f0'></body></html>",
                        "text/html");
                createBrowser(TEST_URL, true /* useOSR */);
                toFront();
            }
        }

        // Returns the bounds of all pixels with |color| in |image|, or null if there are
        // fewer than 1000.
        private static Rectangle find(BufferedImage image, Color color) {
            int count = 0;
            Rectangle bounds = new Rectangle(-1, -1);
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    if (image.getRGB(x, y) != color.getRGB()) continue;
                    count++;
                    bounds.add(new Rectangle(x, y, 1, 1));
                }
            }
            return count < 1000 ? null : bounds;
        }

        // Takes pictures of |component| on the screen until |condition| is met.
        private static BufferedImage awaitImage(Robot robot, Component component,
                Predicate<BufferedImage> condition, String message) throws Exception {
            Rectangle area = new Rectangle();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            for (;;) {
                SwingUtilities.invokeAndWait(
                        ()
                                -> area.setBounds(new Rectangle(
                                        component.getLocationOnScreen(), component.getSize())));
                BufferedImage image = robot.createScreenCapture(area);
                if (condition.test(image)) return image;
                assertTrue(System.nanoTime() < deadline, message);
                robot.delay(50);
            }
        }

        private static void removeAndAdd(boolean repaint) throws Exception {
            Robot robot = new Robot();
            AtomicReference<PageFrame> frame = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> frame.set(new PageFrame()));
            try {
                CefBrowser browser = frame.get().browser_;
                Component component = browser.getUIComponent();
                Component content = frame.get().getContentPane();
                awaitImage(robot, component,
                        image -> find(image, Color.GREEN) != null, "The page was not drawn");
                SwingUtilities.invokeAndWait(() -> {
                    frame.get().getContentPane().remove(component);
                    frame.get().getContentPane().validate();
                    frame.get().getContentPane().repaint();
                });
                awaitImage(robot, content,
                        image -> find(image, Color.GREEN) == null, "The page is still visible");
                SwingUtilities.invokeAndWait(() -> {
                    frame.get().getContentPane().add(component);
                    frame.get().getContentPane().validate();
                });
                if (repaint)
                    browser.executeJavaScript("document.body.style.background='blue'", TEST_URL, 0);
                Color expected = repaint ? Color.BLUE : Color.GREEN;
                awaitImage(robot, component,
                        image -> find(image, expected) != null, "The page was not drawn again");
            } finally {
                SwingUtilities.invokeLater(() -> frame.get().terminateTest());
                frame.get().awaitCompletion();
            }
        }

        @Test
        void staticPageIsDrawnAgain() throws Exception {
            removeAndAdd(false);
        }

        // Control: the page changes after the component was added back.
        @Test
        void changedPageIsDrawnAgain() throws Exception {
            removeAndAdd(true);
        }
    }
}
