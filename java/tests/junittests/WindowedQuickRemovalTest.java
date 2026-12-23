// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.BorderLayout;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// A windowed browser that was removed from its window must not be on the screen.
@ExtendWith(TestSetupExtension.class)
class WindowedQuickRemovalTest {
    private static final String TEST_URL = "https://quick-removal.test/";
    // Nothing else on the screen has this color.
    private static final int COLOR = 0x12AB34;

    private static class RemovalFrame extends TestFrame {
        final CountDownLatch loaded_ = new CountDownLatch(1);

        RemovalFrame() {
            addResource(
                    TEST_URL, "<html><body style='background:#12AB34'></body></html>", "text/html");
            browser_ = client_.createBrowser(TEST_URL, false /* useOSR */, false);
            setBounds(100, 100, 600, 400);
            setVisible(true);
        }

        void addBrowser() {
            getContentPane().add(browser_.getUIComponent(), BorderLayout.CENTER);
            validate();
            // Swing would do this a moment later. It also starts the creation timer.
            getRootPane().paintImmediately(0, 0, getWidth(), getHeight());
        }

        void removeBrowser() {
            getContentPane().remove(browser_.getUIComponent());
            validate();
            repaint();
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            loaded_.countDown();
        }
    }

    @Test
    void removeBeforeCreation() throws Exception {
        run(true);
    }

    // Control: the browser is seen while it is in the window, and not after that.
    @Test
    void removeAfterCreation() throws Exception {
        run(false);
    }

    private static void run(boolean early) throws Exception {
        AtomicReference<RemovalFrame> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> ref.set(new RemovalFrame()));
        RemovalFrame frame = ref.get();
        try {
            SwingUtilities.invokeAndWait(frame::addBrowser);
            if (!early) {
                assertTrue(awaitColor(true, 10), "The browser did not appear");
            }
            SwingUtilities.invokeAndWait(frame::removeBrowser);
            // It is fine if a removed browser is never created.
            boolean loaded = frame.loaded_.await(5, TimeUnit.SECONDS);
            System.out.println("loaded " + loaded);
            if (early)
                assertTrue(
                        !awaitColor(true, 3), "The removed browser is on the screen at " + find());
            else
                assertTrue(
                        awaitColor(false, 5), "The removed browser is on the screen at " + find());
        } finally {
            if (frame.loaded_.getCount() == 0) {
                SwingUtilities.invokeAndWait(() -> {
                    frame.addBrowser();
                    frame.terminateTest();
                });
                frame.awaitCompletion();
            } else {
                frame.client_.dispose();
                SwingUtilities.invokeAndWait(frame::dispose);
            }
        }
    }

    // Waits until the color of the page is on the screen, or until it is not.
    private static boolean awaitColor(boolean expected, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        do {
            if ((find() != null) == expected) return true;
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        return false;
    }

    // Returns the part of the screen that has the color of the page, or null.
    private static Rectangle find() throws Exception {
        BufferedImage image = new Robot().createScreenCapture(
                new Rectangle(Toolkit.getDefaultToolkit().getScreenSize()));
        Rectangle found = null;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getRGB(x, y) & 0xFFFFFF) != COLOR) continue;
                Rectangle pixel = new Rectangle(x, y, 1, 1);
                found = found == null ? pixel : found.union(pixel);
            }
        }
        return found;
    }
}
