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
import org.cef.handler.CefFocusHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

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
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JFrame;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

// After a click from a windowed browser into a Swing text field, the text field must
// get what the user types. Only Linux needs X11 focus to be handed back.
@EnabledOnOs(OS.LINUX)
class BrowserToTextFieldFocusTest {
    @Test
    void clickFromBrowserToTextField() throws Exception {
        assertTrue(runChild("browser").contains("RESULT typed"), "The text field missed a key");
    }

    // Windowless rendering selects another message loop, also for windowed browsers.
    @Test
    void clickFromBrowserToTextFieldWithWindowlessRendering() throws Exception {
        assertTrue(runChild("browser-windowless").contains("RESULT typed"),
                "The text field missed a key");
    }

    // CEF asks for the focus again 100 ms after the browser window got it.
    @Test
    void blurCancelsFocusRequest() throws Exception {
        assertTrue(runChild("late").contains("RESULT ended"), "CEF asked for the focus again");
    }

    // A blur must not make AWT give the focus back to the browser, again and again.
    @Test
    void blurInOnGotFocusEnds() throws Exception {
        assertTrue(runChild("blur").contains("RESULT ended"), "The browser got the focus again");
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
            if (!child.waitFor(180, TimeUnit.SECONDS))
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

    // Child process entry point. Most modes turn off windowless rendering, which the other
    // tests in this JVM need.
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
            settings.windowless_rendering_enabled = args[0].endsWith("windowless");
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
            if (!awaitTitle("READY", 60000)) finish("page did not load");

            Robot robot = new Robot();
            robot.setAutoDelay(30);
            if (args[0].equals("late")) blurBeforeFocusRequest(robot, client, view[0], field);
            if (args[0].equals("blur")) blurInOnGotFocus(robot, client, view[0], field);
            for (int i = 0; i < ROUNDS; i++) {
                SwingUtilities.invokeAndWait(() -> field.setText(""));
                if (!args[0].equals("field")) {
                    SwingUtilities.invokeAndWait(() -> view[0].requestFocusInWindow());
                    focusPage(robot, view[0]);
                } else {
                    click(robot, first);
                }
                titles_.clear();

                click(robot, field);
                type(robot, KeyEvent.VK_C);
                String text = "";
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!text.equals("c") && System.nanoTime() < deadline) {
                    Thread.sleep(10);
                    text = getText(field);
                }
                if (text.equals("c")) continue;
                System.out.println("round " + i + ": text field has '" + text + "' and "
                        + (field.isFocusOwner() ? "has" : "does not have") + " the focus, page got "
                        + titles_);
                finish("missed");
            }
            finish("typed");
        }

        private static void blurBeforeFocusRequest(
                Robot robot, CefClient client, Component view, JTextField field) throws Exception {
            AtomicInteger requests = new AtomicInteger();
            client.addFocusHandler(new CefFocusHandlerAdapter() {
                @Override
                public boolean onSetFocus(CefBrowser browser, FocusSource source) {
                    requests.incrementAndGet();
                    return false;
                }
            });
            client.removeDisplayHandler();
            client.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if (!title.startsWith("CLICKED")) {
                        titles_.add(title);
                        return;
                    }
                    // Hold the UI thread, so that the blur and the request are due together.
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    requests.set(0);
                    browser.setFocus(false);
                    titles_.add(title);
                }
            });
            for (int i = 0; i < ROUNDS; i++) {
                click(robot, field);
                titles_.clear();
                click(robot, view);
                if (!awaitTitle("CLICKED", 60000)) finish("page did not get the click");
                // No request can be due later than this.
                Thread.sleep(300);
                System.out.println("round " + i + ": " + requests + " requests");
                if (requests.get() != 0) finish("repeated");
            }
            finish("ended");
        }

        private static void blurInOnGotFocus(
                Robot robot, CefClient client, Component view, JTextField field) throws Exception {
            AtomicInteger blurs = new AtomicInteger();
            client.addFocusHandler(new CefFocusHandlerAdapter() {
                @Override
                public void onGotFocus(CefBrowser browser) {
                    blurs.incrementAndGet();
                    browser.setFocus(false);
                }
            });
            for (int i = 0; i < ROUNDS; i++) {
                // AWT refuses requestFocusInWindow() until its window is active. Click again
                // if a focus request of CEF was on its way.
                long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
                while (!field.isFocusOwner() && System.nanoTime() < limit) {
                    click(robot, field);
                    for (int j = 0; j < 50 && !field.isFocusOwner(); j++) Thread.sleep(10);
                }
                if (!field.isFocusOwner()) finish("text field did not get the focus");
                blurs.set(0);
                SwingUtilities.invokeAndWait(() -> view.requestFocusInWindow());
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
                while (blurs.get() == 0 && System.nanoTime() < deadline) Thread.sleep(10);
                // Nothing marks the end. CEF asks for the focus again after 100 ms.
                Thread.sleep(300);
                System.out.println("round " + i + ": " + blurs + " blurs");
                if (blurs.get() == 0 || blurs.get() > 3) finish("repeated");
            }
            finish("ended");
        }

        // Clicks on the page and types until the page gets both.
        private static void focusPage(Robot robot, Component view) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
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
