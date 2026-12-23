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

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Painting a window into an image must not change the size of its browser.
@ExtendWith(TestSetupExtension.class)
class WindowedSnapshotScaleTest {
    private static final String TEST_URL = "https://snapshot-scale.test/";

    private static class SnapshotFrame extends TestFrame {
        final CountDownLatch loaded_ = new CountDownLatch(1);
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();
        private int queries_ = 0;

        SnapshotFrame() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            addResource(TEST_URL, "<html><body>Test</body></html>", "text/html");
            createBrowser(TEST_URL, false /* useOSR */);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            loaded_.countDown();
        }

        // Paints the window into an image with |scale| pixels per unit.
        void snapshot(double scale) {
            BufferedImage image = new BufferedImage((int) (getWidth() * scale),
                    (int) (getHeight() * scale), BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = image.createGraphics();
            graphics.scale(scale, scale);
            print(graphics);
            graphics.dispose();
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
    }

    @Test
    void snapshotAtOtherScale() throws Exception {
        // Use another scale than the screen.
        snapshot(0.5);
    }

    // Control: the image has the scale of the screen.
    @Test
    void snapshotAtScreenScale() throws Exception {
        snapshot(1);
    }

    private static void snapshot(double factor) throws Exception {
        AtomicReference<SnapshotFrame> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> ref.set(new SnapshotFrame()));
        SnapshotFrame frame = ref.get();
        try {
            assertTrue(frame.loaded_.await(10, TimeUnit.SECONDS), "The page did not load");
            double screenScale = frame.getGraphicsConfiguration().getDefaultTransform().getScaleX();
            // Before the snapshot, the browser fills its component.
            String width = "" + (int) (frame.browser_.getUIComponent().getWidth() * screenScale);
            String pageWidth = "Math.round(innerWidth * devicePixelRatio)";
            assertEquals(width, frame.await(pageWidth, width, 10), "width before the snapshot");
            // Let pending paint events finish, they would repair the size.
            Thread.sleep(500);
            SwingUtilities.invokeAndWait(() -> frame.snapshot(screenScale * factor));
            // CefBrowserWr repeats the last update after 100 ms.
            Thread.sleep(500);
            assertEquals(width, frame.await(pageWidth, width, 5), "width after the snapshot");
        } finally {
            SwingUtilities.invokeAndWait(frame::terminateTest);
            frame.awaitCompletion();
        }
    }
}
