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
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Point;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.swing.JFrame;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

// After a click from a windowed browser into a Swing text field, the text field must
// get what the user types.
class BrowserToTextFieldFocusTest {
    @Test
    void clickFromBrowserToTextField() throws Exception {
        assertTrue(runChild("browser").contains("RESULT typed"), "The text field missed a key");
    }

    // Control: the browser does not have the focus before the click.
    @Test
    void clickFromTextFieldToTextField() throws Exception {
        assertTrue(runChild("field").contains("RESULT typed"), "The text field missed a key");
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
            if (!child.waitFor(100, TimeUnit.SECONDS))
                System.out.println("Child did not exit");
            else
                System.out.println("exit code " + child.exitValue());
            String text = new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8);
            System.out.println(text);
            return text;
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

    // Child process entry point. Applications without off-screen browsers turn off
    // windowless rendering, which the other tests in this JVM need.
    public static class Child {
        private static final int ROUNDS = 20;
        private static final String PAGE = "data:text/html,<body style='height:400px'><script>"
                + "let n=0;const log=text=>document.title=text+' '+(++n);"
                + "onload=()=>log('READY');onmousedown=()=>log('CLICKED');"
                + "onkeydown=e=>log('KEY '+e.key)</script>";

        private static final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();

        public static void main(String[] args) throws Exception {
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = false;
            settings.root_cache_path = args[1];
            CefClient client = CefApp.getInstance(settings).createClient();
            client.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            JTextField first = new JTextField();
            JTextField field = new JTextField();
            Component[] view = {null};
            SwingUtilities.invokeAndWait(() -> {
                view[0] = client.createBrowser(PAGE, false, false).getUIComponent();
                JFrame window = new JFrame();
                window.add(first, BorderLayout.NORTH);
                window.add(view[0], BorderLayout.CENTER);
                window.add(field, BorderLayout.SOUTH);
                window.setSize(600, 400);
                window.setLocation(100, 100);
                window.setVisible(true);
            });
            if (!awaitTitle("READY", 20000)) finish("page did not load");

            Robot robot = new Robot();
            robot.setAutoDelay(30);
            int missed = 0;
            for (int i = 0; i < ROUNDS; i++) {
                SwingUtilities.invokeAndWait(() -> field.setText(""));
                if (args[0].equals("browser")) {
                    SwingUtilities.invokeAndWait(() -> view[0].requestFocusInWindow());
                    focusPage(robot, view[0]);
                } else {
                    click(robot, first);
                }
                titles_.clear();

                click(robot, field);
                type(robot, KeyEvent.VK_C);
                String text = "";
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (!text.equals("c") && System.nanoTime() < deadline) {
                    Thread.sleep(10);
                    text = getText(field);
                }
                if (text.equals("c")) continue;
                missed++;
                System.out.println("round " + i + ": text field has '" + text + "' and "
                        + (field.isFocusOwner() ? "has" : "does not have") + " the focus, page got "
                        + titles_);
            }
            System.out.println("The text field missed " + missed + " of " + ROUNDS + " keys");
            finish(missed == 0 ? "typed" : "missed");
        }

        // Clicks on the page and types until the page gets both.
        private static void focusPage(Robot robot, Component view) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (System.nanoTime() < deadline) {
                titles_.clear();
                click(robot, view);
                if (!awaitTitle("CLICKED", 500)) continue;
                type(robot, KeyEvent.VK_A);
                if (awaitTitle("KEY a", 1000)) return;
            }
            finish("page did not get the focus");
        }

        private static boolean awaitTitle(String prefix, long timeoutMs) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            for (;;) {
                String title = titles_.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (title == null) return false;
                if (title.startsWith(prefix)) return true;
            }
        }

        private static String getText(JTextField field) throws Exception {
            String[] text = {null};
            SwingUtilities.invokeAndWait(() -> text[0] = field.getText());
            return text[0];
        }

        private static void click(Robot robot, Component component) throws Exception {
            Point point = new Point(component.getWidth() / 2, component.getHeight() / 2);
            SwingUtilities.invokeAndWait(
                    () -> SwingUtilities.convertPointToScreen(point, component));
            robot.mouseMove(point.x, point.y);
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
            robot.waitForIdle();
        }

        private static void type(Robot robot, int code) {
            robot.keyPress(code);
            robot.keyRelease(code);
            robot.waitForIdle();
        }

        private static void finish(String result) {
            System.out.println("RESULT " + result);
            System.out.flush();
            Runtime.getRuntime().halt(0);
        }
    }
}
