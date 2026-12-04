// Copyright (c) 2019 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefSettings.LogSeverity;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefCursorInfo;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.Cursor;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Test the DisplayHandler implementation.
@ExtendWith(TestSetupExtension.class)
class DisplayHandlerTest {
    private final String testUrl_ = "https://jcef.test/test.html";
    private final String testContent_ =
            "<html><head><title>Test Title</title></head><body>Test!</body></html>";

    private boolean gotCallback_ = false;

    @Test
    void onTitleChange() {
        TestFrame frame = new TestFrame() {
            @Override
            protected void setupTest() {
                client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                    @Override
                    public void onTitleChange(CefBrowser browser, String title) {
                        // Ignore notifications delivered while the browser is closing.
                        if (gotCallback_) return;
                        gotCallback_ = true;
                        assertEquals("Test Title", title);
                        terminateTest();
                    }
                });

                addResource(testUrl_, testContent_, "text/html");

                createBrowser(testUrl_);

                super.setupTest();
            }
        };

        frame.awaitCompletion();

        assertTrue(gotCallback_);
    }

    @Test
    void onAddressChange() {
        TestFrame frame = new TestFrame() {
            @Override
            protected void setupTest() {
                client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                    @Override
                    public void onAddressChange(CefBrowser browser, CefFrame frame, String url) {
                        // Ignore notifications delivered while the browser is closing.
                        if (gotCallback_) return;
                        gotCallback_ = true;
                        assertEquals(url, testUrl_);
                        terminateTest();
                    }
                });

                addResource(testUrl_, testContent_, "text/html");

                createBrowser(testUrl_);

                super.setupTest();
            }
        };

        frame.awaitCompletion();

        assertTrue(gotCallback_);
    }

    private static final long TIMEOUT_SECONDS = 10;
    private static final String OSR_URL = "https://display.test/page.html";

    // Records display handler callbacks for an OSR browser and sends it mouse
    // input.
    private static final class DisplayFrame extends TestFrame {
        final CompletableFuture<Void> loaded = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        final BlockingQueue<String> events = new LinkedBlockingQueue<>();
        final BlockingQueue<CefCursorInfo> customCursors = new LinkedBlockingQueue<>();

        DisplayFrame(String body) {
            setAutoRequestFocus(false);
            setFocusableWindowState(false);
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onFullscreenModeChange(CefBrowser browser, boolean fullscreen) {
                    events.add("fullscreen:" + fullscreen);
                }

                @Override
                public boolean onTooltip(CefBrowser browser, String text) {
                    events.add("tooltip:" + text);
                    return false;
                }

                @Override
                public void onStatusMessage(CefBrowser browser, String value) {
                    events.add("status:" + value);
                }

                @Override
                public boolean onConsoleMessage(CefBrowser browser, LogSeverity level,
                        String message, String source, int line) {
                    events.add("console:" + level + ":" + message + ":" + source + ":" + line);
                    return true;
                }

                @Override
                public boolean onCursorChange(CefBrowser browser, int cursorType) {
                    events.add("cursor:" + cursorType);
                    return false;
                }

                @Override
                public boolean onCursorChange(
                        CefBrowser browser, int cursorType, CefCursorInfo info) {
                    if (info == null) return onCursorChange(browser, cursorType);
                    // Let the OSR browser convert the custom cursor before
                    // reporting it, so its cursor update is already queued
                    // on the EDT.
                    boolean handled =
                            browser.getRenderHandler().onCursorChange(browser, cursorType, info);
                    customCursors.add(info);
                    onCursorChange(browser, cursorType);
                    return handled;
                }
            });
            addResource(OSR_URL,
                    "<html><head><style>html,body{margin:0;height:100%}"
                            + "div{position:absolute;top:0;width:40px;height:40px}</style>"
                            + "</head><body>" + body + "</body></html>",
                    "text/html");
            createBrowser(OSR_URL, true /* useOSR */);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loaded.complete(null);
        }

        private void dispatch(int id, int x, int y, int modifiers, int button) throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                Component component = browser_.getUIComponent();
                MouseEvent event = new MouseEvent(component, id, System.currentTimeMillis(),
                        modifiers, x, y, 1, false, button);
                if (id == MouseEvent.MOUSE_MOVED) {
                    for (MouseMotionListener listener : component.getMouseMotionListeners())
                        listener.mouseMoved(event);
                } else {
                    for (MouseListener listener : component.getMouseListeners()) {
                        if (id == MouseEvent.MOUSE_PRESSED) listener.mousePressed(event);
                        if (id == MouseEvent.MOUSE_RELEASED) listener.mouseReleased(event);
                    }
                }
            });
        }

        // Repeats the action until an event with the prefix is received, and
        // returns that event. The renderer ignores input until it is ready.
        String repeatUntil(String prefix, Action action) throws Exception {
            loaded.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            while (System.nanoTime() < deadline) {
                action.run();
                String event = events.poll(100, TimeUnit.MILLISECONDS);
                while (event != null) {
                    if (event.startsWith(prefix)) return event.substring(prefix.length());
                    event = events.poll();
                }
            }
            throw new AssertionError("timed out waiting for " + prefix);
        }

        String moveUntil(int x, int y, String prefix) throws Exception {
            return repeatUntil(prefix, () -> dispatch(MouseEvent.MOUSE_MOVED, x, y, 0, 0));
        }

        String clickUntil(int x, int y, String prefix) throws Exception {
            return repeatUntil(prefix, () -> {
                browser_.setFocus(true);
                dispatch(MouseEvent.MOUSE_PRESSED, x, y, InputEvent.BUTTON1_DOWN_MASK,
                        MouseEvent.BUTTON1);
                dispatch(MouseEvent.MOUSE_RELEASED, x, y, 0, MouseEvent.BUTTON1);
            });
        }

        // Returns the next event with the prefix, skipping others.
        String await(String prefix) throws Exception {
            loaded.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            while (true) {
                long remaining = deadline - System.nanoTime();
                String event = events.poll(Math.max(0, remaining), TimeUnit.NANOSECONDS);
                if (event == null) throw new AssertionError("timed out waiting for " + prefix);
                if (event.startsWith(prefix)) return event.substring(prefix.length());
            }
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        void closeAndWait() throws Exception {
            SwingUtilities.invokeAndWait(this::terminateTest);
            closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }

    private interface Action {
        void run() throws Exception;
    }

    private static DisplayFrame open(String body) throws Exception {
        AtomicReference<DisplayFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DisplayFrame(body)));
        return frame.get();
    }

    @Test
    void onConsoleMessage() throws Exception {
        DisplayFrame frame = open("<script>\nconsole.log('log message');\n"
                + "console.warn('warn message');\nconsole.error('error message');\n"
                + "console.debug('debug message');\n</script>");
        try {
            assertEquals("LOGSEVERITY_INFO:log message:" + OSR_URL + ":2", frame.await("console:"));
            assertEquals(
                    "LOGSEVERITY_WARNING:warn message:" + OSR_URL + ":3", frame.await("console:"));
            assertEquals(
                    "LOGSEVERITY_ERROR:error message:" + OSR_URL + ":4", frame.await("console:"));
            assertEquals(
                    "LOGSEVERITY_VERBOSE:debug message:" + OSR_URL + ":5", frame.await("console:"));
        } finally {
            frame.closeAndWait();
        }
    }

    @Test
    void onStatusMessageAndTooltip() throws Exception {
        DisplayFrame frame = open("<a href='https://display.test/link.html'>"
                + "<div style='left:0'></div></a>"
                + "<div style='left:100px' title='Tooltip text'></div>");
        try {
            // The status starts empty and shows the URL of the hovered link.
            assertEquals("display.test/link.html", frame.moveUntil(20, 20, "status:https://"));
            assertEquals("Tooltip text", frame.moveUntil(120, 20, "tooltip:"));
        } finally {
            frame.closeAndWait();
        }
    }

    @Test
    void onCursorChange() throws Exception {
        String[] styles = {"crosshair", "pointer", "text", "wait", "e-resize", "n-resize",
                "ne-resize", "nw-resize", "s-resize", "se-resize", "sw-resize", "w-resize", "move",
                "help"};
        int[] expected = {Cursor.CROSSHAIR_CURSOR, Cursor.HAND_CURSOR, Cursor.TEXT_CURSOR,
                Cursor.WAIT_CURSOR, Cursor.E_RESIZE_CURSOR, Cursor.N_RESIZE_CURSOR,
                Cursor.NE_RESIZE_CURSOR, Cursor.NW_RESIZE_CURSOR, Cursor.S_RESIZE_CURSOR,
                Cursor.SE_RESIZE_CURSOR, Cursor.SW_RESIZE_CURSOR, Cursor.W_RESIZE_CURSOR,
                Cursor.MOVE_CURSOR,
                // "help" has no AWT cursor, so it maps to DEFAULT_CURSOR through
                // the default: fallback.
                Cursor.DEFAULT_CURSOR};
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < styles.length; i++) {
            body.append("<div style='left:" + (i * 40) + "px;cursor:" + styles[i] + "'></div>");
        }
        DisplayFrame frame = open(body.toString());
        try {
            for (int i = 0; i < styles.length; i++) {
                assertEquals(String.valueOf(expected[i]),
                        frame.moveUntil(i * 40 + 20, 20, "cursor:"), styles[i]);
            }
        } finally {
            frame.closeAndWait();
        }
    }

    @Test
    void onCursorChangeCustom() throws Exception {
        // A 4x4 opaque red PNG with the hotspot at (1, 2).
        String png =
                "iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAYAAACp8Z5+AAAAEklEQVR4nGP4z8DwHxkzkC4AADxAH+HggXe0AAAAAElFTkSuQmCC";
        DisplayFrame frame = open("<div style='left:0;cursor:url(data:image/png;base64," + png
                + ") 1 2,auto'></div>");
        try {
            assertEquals(String.valueOf(Cursor.DEFAULT_CURSOR), frame.moveUntil(20, 20, "cursor:"));
            CefCursorInfo info = frame.customCursors.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(info);
            // The pixels are scaled for the device scale factor.
            float scale = info.imageScaleFactor;
            assertEquals(Math.round(4 * scale), info.width);
            assertEquals(Math.round(4 * scale), info.height);
            assertEquals(Math.round(1 * scale), info.hotspotX);
            assertEquals(Math.round(2 * scale), info.hotspotY);
            byte[] bgra = info.getBGRA();
            assertEquals(info.width * info.height * 4, bgra.length);
            // Blue, green, red and alpha of the first pixel.
            assertEquals(0, bgra[0]);
            assertEquals(0, bgra[1]);
            assertEquals((byte) 255, bgra[2]);
            assertEquals((byte) 255, bgra[3]);

            // The OSR browser shows it as an AWT custom cursor.
            AtomicReference<Cursor> cursor = new AtomicReference<>();
            SwingUtilities.invokeAndWait(
                    () -> cursor.set(frame.browser_.getUIComponent().getCursor()));
            assertEquals(Cursor.CUSTOM_CURSOR, cursor.get().getType());
        } finally {
            frame.closeAndWait();
        }
    }

    @Test
    void onFullscreenModeChange() throws Exception {
        DisplayFrame frame = open("<div style='left:0;width:100%;height:100%'"
                + " onclick='document.documentElement.requestFullscreen()'></div>");
        try {
            assertEquals("true", frame.clickUntil(20, 20, "fullscreen:"));
            frame.browser_.executeJavaScript("document.exitFullscreen();", OSR_URL, 0);
            assertEquals("false", frame.await("fullscreen:"));
        } finally {
            frame.closeAndWait();
        }
    }
}
