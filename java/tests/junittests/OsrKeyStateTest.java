// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.cef.browser.CefBrowser;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// A page in an off-screen browser must see key repeat, Caps Lock and Num Lock.
@ExtendWith(TestSetupExtension.class)
class OsrKeyStateTest {
    private static final String TEST_URL = "https://osr-key-state.test/";

    private static class KeyFrame extends TestFrame {
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();

        KeyFrame() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            addResource(TEST_URL,
                    "<html><head><title>READY</title></head><body><input autofocus><script>let n=0;"
                            + "onkeydown=e=>document.title=(e.key=='x'?'X':'KEY'+(++n))"
                            + "+':repeat='+e.repeat"
                            + "+' caps='+e.getModifierState('CapsLock')"
                            + "+' num='+e.getModifierState('NumLock')</script></body></html>",
                    "text/html");
            createBrowser(TEST_URL, true /* useOSR */);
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
        void send(int type, int code, char character) throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                browser_.setFocus(true);
                Component component = browser_.getUIComponent();
                KeyEvent event = new KeyEvent(
                        component, type, System.currentTimeMillis(), 0, code, character);
                for (KeyListener listener : component.getKeyListeners()) {
                    if (type == KeyEvent.KEY_PRESSED)
                        listener.keyPressed(event);
                    else
                        listener.keyReleased(event);
                }
            });
        }

        void press(char character) throws Exception {
            send(KeyEvent.KEY_PRESSED, KeyEvent.VK_A, character);
        }

        // Input is ignored until the page has been drawn.
        void awaitInput() throws Exception {
            awaitTitle("READY", "The page did not load");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (titles_.stream().noneMatch(title -> title.startsWith("X:"))) {
                assertTrue(System.nanoTime() < deadline, "The page did not get the X key");
                send(KeyEvent.KEY_PRESSED, KeyEvent.VK_X, 'x');
                send(KeyEvent.KEY_RELEASED, KeyEvent.VK_X, 'x');
                Thread.sleep(50);
            }
        }
    }

    @Test
    void repeatedKeyIsReported() throws Exception {
        AtomicReference<KeyFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new KeyFrame()));
        try {
            frame.get().awaitInput();
            frame.get().press('a');
            assertEquals("repeat=false caps=false num=false",
                    frame.get().awaitTitle("KEY1:", "The page did not get the key"));
            // No release in between: the key is held.
            frame.get().press('a');
            assertEquals("repeat=true caps=false num=false",
                    frame.get().awaitTitle("KEY2:", "The page did not get the key"));
        } finally {
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
        }
    }

    private static void setLock(Robot robot, int code, boolean on) throws Exception {
        Toolkit toolkit = Toolkit.getDefaultToolkit();
        if (toolkit.getLockingKeyState(code) == on) return;
        robot.keyPress(code);
        robot.keyRelease(code);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (toolkit.getLockingKeyState(code) != on) {
            assertTrue(System.nanoTime() < deadline, "The lock did not change");
            Thread.sleep(20);
        }
    }

    // Turns the lock with key |code| on and returns what the page sees.
    private static String pressWithLock(int code, char character) throws Exception {
        Robot robot = new Robot();
        AtomicReference<KeyFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new KeyFrame()));
        try {
            frame.get().awaitInput();
            setLock(robot, code, true);
            frame.get().press(character);
            return frame.get().awaitTitle("KEY1:", "The page did not get the key");
        } finally {
            setLock(robot, code, false);
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
        }
    }

    @Test
    void capsLockIsReported() throws Exception {
        assertEquals("repeat=false caps=true num=false", pressWithLock(KeyEvent.VK_CAPS_LOCK, 'A'));
    }

    @Test
    void numLockIsReported() throws Exception {
        assertEquals("repeat=false caps=false num=true", pressWithLock(KeyEvent.VK_NUM_LOCK, 'a'));
    }
}
