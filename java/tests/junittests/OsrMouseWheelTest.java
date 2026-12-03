// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseWheelEvent;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Exercise AWT mouse wheel events forwarded to an off-screen browser.
@ExtendWith(TestSetupExtension.class)
class OsrMouseWheelTest {
    private static final String URL = "https://jcef.test/mouse-wheel.html";
    // The page reports its scroll position once each wheel scroll has finished.
    // After the ready title it changes the background so that at least one more
    // frame is painted.
    private static final String PAGE = "<html><head><style>"
            + "body{margin:0;width:5000px;height:5000px}</style></head><body><script>"
            + "let count=0;"
            + "addEventListener('scrollend',()=>document.title="
            + "'scrolled:'+(++count)+':'+scrollX+':'+scrollY);"
            + "requestAnimationFrame(()=>requestAnimationFrame(()=>{document.title='ready';"
            + "requestAnimationFrame(()=>document.body.style.background='#eee');}));"
            + "</script></body></html>";
    private static final long TIMEOUT_SECONDS = 10;

    private static final class WheelFrame extends TestFrame implements AutoCloseable {
        final CompletableFuture<Void> ready = new CompletableFuture<>();
        final CompletableFuture<Void> painted = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        final BlockingQueue<String> positions = new LinkedBlockingQueue<>();

        WheelFrame() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if (title.equals("ready")) ready.complete(null);
                    if (title.startsWith("scrolled:")) positions.add(title);
                }
            });
            addResource(URL, PAGE, "text/html");
            createBrowser(URL, true /* useOSR */);
            browser_.getRenderHandler().addOnPaintListener(event -> {
                if (ready.isDone() && !event.getPopup()) painted.complete(null);
            });
        }

        // Chromium discards input that arrives before the browser has received the
        // first frame, so wait for a paint that follows the ready title.
        void awaitReady() throws Exception {
            ready.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            painted.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        // Dispatch one wheel notch scrolling |pixels| units and return the page's
        // resulting {scrollX, scrollY}.
        int[] wheel(int rotation, int pixels, int modifiers) throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                Component component = browser_.getUIComponent();
                component.dispatchEvent(new MouseWheelEvent(component, MouseWheelEvent.MOUSE_WHEEL,
                        System.currentTimeMillis(), modifiers, 50, 50, 0, false,
                        MouseWheelEvent.WHEEL_UNIT_SCROLL, pixels, rotation));
            });
            String title = positions.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (title == null) throw new TimeoutException("No scroll after wheel event");
            String[] parts = title.split(":");
            return new int[] {
                    Math.round(Float.parseFloat(parts[2])), Math.round(Float.parseFloat(parts[3]))};
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        @Override
        public void close() throws Exception {
            try {
                SwingUtilities.invokeAndWait(this::terminateTest);
                closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } finally {
                SwingUtilities.invokeAndWait(this::dispose);
            }
        }
    }

    @Test
    void wheelScrollsInAwtDirection() throws Exception {
        AtomicReference<WheelFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new WheelFrame()));
        try (WheelFrame current = frame.get()) {
            current.awaitReady();

            // AWT reports a positive rotation when the wheel moves towards the user.
            // Scrolled pixels depend on platform scaling, so compare positions only.
            int[] down = current.wheel(1, 100, 0);
            assertEquals(0, down[0]);
            assertTrue(down[1] > 0, "positive rotation scrolls down, got y=" + down[1]);

            // A smaller amount in the other direction proves the amount is honored.
            int[] up = current.wheel(-1, 50, 0);
            assertEquals(0, up[0]);
            assertTrue(up[1] > 0 && up[1] < down[1],
                    "negative rotation scrolls up, got y=" + down[1] + " then " + up[1]);

            // Shift turns vertical wheel rotation into horizontal scrolling.
            int[] right = current.wheel(1, 100, InputEvent.SHIFT_DOWN_MASK);
            assertTrue(right[0] > 0, "shifted positive rotation scrolls right, got x=" + right[0]);
            assertEquals(up[1], right[1]);

            int[] left = current.wheel(-1, 50, InputEvent.SHIFT_DOWN_MASK);
            assertTrue(left[0] > 0 && left[0] < right[0],
                    "shifted negative rotation scrolls left, got x=" + right[0] + " then "
                            + left[0]);
            assertEquals(up[1], left[1]);
        }
    }
}
