// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.cef.browser.CefBrowser;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.Robot;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JTextField;
import javax.swing.SwingUtilities;

// The Tab key must reach the page in an off-screen browser, as other keys do.
@ExtendWith(TestSetupExtension.class)
class OsrTabKeyTest {
    private static final String TEST_URL = "https://osr-tab.test/";

    private static class TabFrame extends TestFrame {
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();

        TabFrame() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            addResource(TEST_URL,
                    "<html><head><title>READY</title></head><body><input autofocus><input>"
                            + "<script>onkeydown=e=>document.title='KEY:'+e.key</script></body></html>",
                    "text/html");
            // Another component that can take the focus.
            getContentPane().add(new JTextField(), BorderLayout.SOUTH);
            createBrowser(TEST_URL, true /* useOSR */);
            toFront();
        }

        // Returns the rest of the first title that starts with |prefix|.
        String awaitTitle(String prefix, String message) throws InterruptedException {
            List<String> seen = new ArrayList<>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            for (;;) {
                String title = titles_.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (title == null) break;
                if (title.startsWith(prefix)) return title.substring(prefix.length());
                seen.add(title);
            }
            return fail(message + ", titles: " + seen);
        }
        void awaitFocus() throws Exception {
            Component component = browser_.getUIComponent();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner()
                    != component) {
                assertTrue(System.nanoTime() < deadline, "The browser did not get the focus");
                SwingUtilities.invokeAndWait(() -> component.requestFocus());
                Thread.sleep(50);
            }
        }
    }

    private static void type(Robot robot, int code) {
        robot.keyPress(code);
        robot.keyRelease(code);
        robot.waitForIdle();
    }

    @Test
    void tabReachesPage() throws Exception {
        Robot robot = new Robot();
        AtomicReference<TabFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new TabFrame()));
        try {
            frame.get().awaitTitle("READY", "The page did not load");
            frame.get().awaitFocus();
            // Input is ignored until the page has been drawn.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!frame.get().titles_.contains("KEY:a")) {
                assertTrue(System.nanoTime() < deadline, "The page did not get the A key");
                type(robot, KeyEvent.VK_A);
            }
            type(robot, KeyEvent.VK_TAB);
            frame.get().awaitTitle("KEY:Tab", "The page did not get the Tab key");
        } finally {
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
        }
    }
}
