// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.SwingUtilities;

// Tests CefBrowser methods called from threads other than the CEF UI thread.
@ExtendWith(TestSetupExtension.class)
class CefBrowserThreadTest {
    private static final String TEST_URL = "https://thread.test/test.html";
    private static final String TEST_CONTENT = "<html><body>Thread test</body></html>";

    private static class LoadedFrame extends TestFrame {
        final CountDownLatch loaded_ = new CountDownLatch(1);

        @Override
        protected void setupTest() {
            addResource(TEST_URL, TEST_CONTENT, "text/html");
            createBrowser(TEST_URL);
            super.setupTest();
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loaded_.countDown();
        }

        CefBrowser awaitLoaded() throws InterruptedException {
            assertTrue(loaded_.await(30, TimeUnit.SECONDS), "page load timed out");
            return browser_;
        }

        void closeAndWait() {
            SwingUtilities.invokeLater(() -> terminateTest());
            awaitCompletion();
        }
    }

    // getZoomLevel() called off the UI thread must report the zoom level even
    // when the UI thread is busy for a while (here: the AWT event thread, which
    // runs the CEF message loop work, executes a long task).
    @Test
    void getZoomLevelWhileUiThreadBusy() throws Exception {
        LoadedFrame frame = new LoadedFrame();
        try {
            CefBrowser browser = frame.awaitLoaded();
            browser.setZoomLevel(2.0);
            double zoom = 0.0;
            for (int i = 0; i < 100 && zoom != 2.0; ++i) zoom = browser.getZoomLevel();
            assertEquals(2.0, zoom, "zoom level never applied");

            CountDownLatch busy = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            SwingUtilities.invokeLater(() -> {
                busy.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                }
            });
            assertTrue(busy.await(10, TimeUnit.SECONDS));
            try {
                zoom = browser.getZoomLevel();
            } finally {
                release.countDown();
            }
            assertEquals(2.0, zoom);
        } finally {
            frame.closeAndWait();
        }
    }

    // Browser getters called off the UI thread while the browser closes must not
    // dereference a missing main frame: CEF's GetMainFrame() returns null once
    // the browser is closing.
    @Test
    void getUrlWhileClosing() throws Exception {
        for (int iteration = 0; iteration < 50; ++iteration) {
            LoadedFrame frame = new LoadedFrame();
            CefBrowser browser = frame.awaitLoaded();
            AtomicBoolean stop = new AtomicBoolean(false);
            Thread[] pollers = new Thread[16];
            for (int i = 0; i < pollers.length; ++i) {
                pollers[i] = new Thread(() -> {
                    while (!stop.get()) browser.getURL();
                });
                pollers[i].start();
            }
            try {
                frame.closeAndWait();
            } finally {
                stop.set(true);
                for (Thread poller : pollers) poller.join(10000);
            }
        }
    }
}
