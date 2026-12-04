// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Test CefRequestHandler.onOpenURLFromTab() and onRenderProcessTerminated() in
// an OSR browser.
@ExtendWith(TestSetupExtension.class)
class RequestHandlerTest {
    private static final String URL = "https://request-handler.test/page.html";
    private static final String LINK_URL = "https://request-handler.test/link.html";
    private static final long TIMEOUT_SECONDS = 10;

    private static final class HandlerFrame extends TestFrame {
        final BlockingQueue<String> loads = new LinkedBlockingQueue<>();
        final BlockingQueue<String> events = new LinkedBlockingQueue<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();

        HandlerFrame() {
            setAutoRequestFocus(false);
            setFocusableWindowState(false);
            addResource(URL,
                    "<html><head><style>html,body{margin:0;height:100%}"
                            + "a{display:block;width:100%;height:100%}</style></head>"
                            + "<body><a href='" + LINK_URL + "'>link</a></body></html>",
                    "text/html");
            addResource(LINK_URL, "<html><body>link</body></html>", "text/html");
            createBrowser(URL, true /* useOSR */);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loads.add(frame.getURL());
        }

        @Override
        public boolean onOpenURLFromTab(
                CefBrowser browser, CefFrame frame, String targetUrl, boolean userGesture) {
            events.add("open:" + frame.isMain() + ":" + targetUrl + ":" + userGesture);
            // Cancel the navigation.
            return true;
        }

        @Override
        public void onRenderProcessTerminated(
                CefBrowser browser, TerminationStatus status, int errorCode, String errorString) {
            events.add("terminated:" + status + ":" + (errorString != null));
        }

        String awaitLoad() throws Exception {
            String url = loads.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(url, "load timed out");
            return url;
        }

        private void middleClick() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                Component component = browser_.getUIComponent();
                long when = System.currentTimeMillis();
                MouseEvent pressed = new MouseEvent(component, MouseEvent.MOUSE_PRESSED, when,
                        InputEvent.BUTTON2_DOWN_MASK, 20, 20, 1, false, MouseEvent.BUTTON2);
                MouseEvent released = new MouseEvent(component, MouseEvent.MOUSE_RELEASED, when, 0,
                        20, 20, 1, false, MouseEvent.BUTTON2);
                for (MouseListener listener : component.getMouseListeners()) {
                    listener.mousePressed(pressed);
                    listener.mouseReleased(released);
                }
            });
        }

        // Middle-clicks until an event is received. The renderer ignores input
        // until it is ready.
        String middleClickUntilEvent() throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            while (System.nanoTime() < deadline) {
                middleClick();
                String event = events.poll(100, TimeUnit.MILLISECONDS);
                if (event != null) return event;
            }
            throw new AssertionError("timed out waiting for onOpenURLFromTab");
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

    private static HandlerFrame open() throws Exception {
        AtomicReference<HandlerFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new HandlerFrame()));
        assertEquals(URL, frame.get().awaitLoad());
        return frame.get();
    }

    @Test
    void middleClickedLinkCallsOnOpenURLFromTab() throws Exception {
        HandlerFrame frame = open();
        try {
            // A middle click opens the link in a new tab.
            assertEquals("open:true:" + LINK_URL + ":true", frame.middleClickUntilEvent());
        } finally {
            frame.closeAndWait();
        }
    }

    @Test
    void killedRendererCallsOnRenderProcessTerminated() throws Exception {
        HandlerFrame frame = open();
        try {
            frame.browser_.loadURL("chrome://kill");
            assertEquals("terminated:TS_PROCESS_WAS_KILLED:true",
                    frame.events.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            // A new renderer process loads the next page.
            frame.browser_.loadURL(URL);
            assertEquals(URL, frame.awaitLoad());
        } finally {
            frame.closeAndWait();
        }
    }
}
