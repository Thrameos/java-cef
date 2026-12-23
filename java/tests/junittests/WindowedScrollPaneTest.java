// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Robot;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

// A windowed browser in a scroll pane must keep its size and move with the
// scroll position.
@ExtendWith(TestSetupExtension.class)
class WindowedScrollPaneTest {
    private static final String TEST_URL = "https://scroll-pane.test/";
    private static final int PAGE_WIDTH = 300;
    private static final int PAGE_HEIGHT = 700;

    private static class ScrollFrame extends TestFrame {
        final CountDownLatch loaded_ = new CountDownLatch(1);
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();
        final JScrollPane pane_;
        private int queries_ = 0;

        ScrollFrame(int height) {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            // The first 200 pixels are red, the rest is blue.
            addResource(TEST_URL,
                    "<!DOCTYPE html><html><body style='margin:0;overflow:hidden;background:#00f'>"
                            + "<div style='height:200px;background:#f00'></div></body></html>",
                    "text/html");
            browser_ = client_.createBrowser(TEST_URL, false /* useOSR */, false);
            browser_.getUIComponent().setPreferredSize(new Dimension(PAGE_WIDTH, PAGE_HEIGHT));
            pane_ = new JScrollPane(browser_.getUIComponent());
            getContentPane().add(pane_);
            setSize(400, height);
            setVisible(true);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            loaded_.countDown();
        }

        void scrollTo(int y) throws Exception {
            SwingUtilities.invokeAndWait(
                    () -> pane_.getViewport().setViewPosition(new Point(0, y)));
        }

        // Asks the page for |expression| until it equals |expected| or time is up.
        String await(String expression, String expected, int seconds) throws Exception {
            String value = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
            do {
                titles_.clear();
                String id = "Q" + ++queries_ + ":";
                browser_.executeJavaScript(
                        "document.title = '" + id + "' + (" + expression + ")", "", 0);
                String title = titles_.poll(2, TimeUnit.SECONDS);
                if (title != null && title.startsWith(id)) value = title.substring(id.length());
                if (expected.equals(value)) break;
                Thread.sleep(50);
            } while (System.nanoTime() < deadline);
            return value;
        }

        // Waits for |expected| at |y| pixels below the top of the visible part.
        Color awaitColor(int y, Color expected) throws Exception {
            Robot robot = new Robot();
            Color color;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            do {
                Point top = pane_.getViewport().getLocationOnScreen();
                color = robot.getPixelColor(top.x + 100, top.y + y);
                if (color.equals(expected)) break;
                Thread.sleep(50);
            } while (System.nanoTime() < deadline);
            return color;
        }

        // Checks that the page has the height of its component.
        void checkHeight(String message) throws Exception {
            // CefBrowserWr repeats the last update after 100 ms.
            Thread.sleep(500);
            double scale = getGraphicsConfiguration().getDefaultTransform().getScaleX();
            String height = "" + (int) (browser_.getUIComponent().getHeight() * scale);
            String page = await("Math.round(innerHeight * devicePixelRatio)", height, 5);
            assertEquals(height, page, message);
        }
    }

    @Test
    void sizeInSmallScrollPane() throws Exception {
        run(400, frame -> {
            frame.scrollTo(100);
            frame.checkHeight("page height after scrolling");
        });
    }

    @Test
    void contentInSmallScrollPane() throws Exception {
        run(400, frame -> {
            assertEquals(Color.RED, frame.awaitColor(50, Color.RED), "before scrolling");
            // Now the visible part starts below the red area.
            frame.scrollTo(250);
            assertEquals(Color.BLUE, frame.awaitColor(50, Color.BLUE), "top after scrolling");
            assertEquals(Color.BLUE, frame.awaitColor(300, Color.BLUE), "bottom after scrolling");
        });
    }

    // Control: the scroll pane shows the whole browser.
    @Test
    void largeScrollPane() throws Exception {
        run(PAGE_HEIGHT + 100, frame -> {
            frame.checkHeight("page height");
            assertEquals(Color.RED, frame.awaitColor(50, Color.RED), "top of the page");
            assertEquals(Color.BLUE, frame.awaitColor(300, Color.BLUE), "rest of the page");
        });
    }

    private interface Body {
        void run(ScrollFrame frame) throws Exception;
    }

    private static void run(int windowHeight, Body body) throws Exception {
        AtomicReference<ScrollFrame> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> ref.set(new ScrollFrame(windowHeight)));
        ScrollFrame frame = ref.get();
        try {
            assertTrue(frame.loaded_.await(10, TimeUnit.SECONDS), "The page did not load");
            body.run(frame);
        } finally {
            SwingUtilities.invokeAndWait(frame::terminateTest);
            frame.awaitCompletion();
        }
    }
}
