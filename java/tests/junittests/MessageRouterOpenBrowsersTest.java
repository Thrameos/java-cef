// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefMessageRouter;
import org.cef.browser.CefMessageRouter.CefMessageRouterConfig;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.BorderLayout;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

// A router that is added to a client must reach all its open browsers.
@ExtendWith(TestSetupExtension.class)
class MessageRouterOpenBrowsersTest {
    private static final String FIRST_URL = "https://first.test/open-browsers.html";
    private static final String SECOND_URL = "https://second.test/open-browsers.html";

    @Test
    void addedRouterReachesBothBrowsers() throws Exception {
        runTest("bothBrowsers", true);
    }

    @Test
    void addedRouterReachesSingleBrowser() throws Exception {
        runTest("singleBrowser", false);
    }

    private void runTest(String function, boolean two) throws Exception {
        CefMessageRouter router =
                CefMessageRouter.create(new CefMessageRouterConfig(function, function + "Cancel"));
        AtomicReference<Browsers> created = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> created.set(new Browsers()));
        Browsers browsers = created.get();
        try {
            browsers.openFirst();
            if (two) browsers.openSecond();
            browsers.client().addMessageRouter(router);
            String expected = two ? "function function" : "function";
            String actual = browsers.typeAfterReload(browsers.first(), FIRST_URL, function);
            if (two)
                actual += " " + browsers.typeAfterReload(browsers.second(), SECOND_URL, function);
            assertEquals(expected, actual);
        } finally {
            browsers.close();
            router.dispose();
        }
    }

    // One client with up to two browsers, each in its own window.
    private static final class Browsers extends TestFrame {
        private final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> loads_ = new LinkedBlockingQueue<>();
        private final CountDownLatch firstClosed_ = new CountDownLatch(1);
        private final CountDownLatch secondClosed_ = new CountDownLatch(1);
        private JFrame secondFrame_ = null;
        private CefBrowser second_ = null;
        private int evaluations_ = 0;

        @Override
        protected void setupTest() {
            addResource(FIRST_URL, "<html></html>", "text/html");
            addResource(SECOND_URL, "<html></html>", "text/html");
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
        }

        CefClient client() {
            return client_;
        }

        CefBrowser first() {
            return browser_;
        }

        CefBrowser second() {
            return second_;
        }

        void openFirst() throws Exception {
            SwingUtilities.invokeAndWait(() -> createBrowser(FIRST_URL));
            awaitItem(loads_, FIRST_URL);
        }

        void openSecond() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                second_ = client_.createBrowser(SECOND_URL, false, false);
                secondFrame_ = new JFrame();
                secondFrame_.getContentPane().add(second_.getUIComponent(), BorderLayout.CENTER);
                secondFrame_.setSize(800, 600);
                secondFrame_.setVisible(true);
            });
            awaitItem(loads_, SECOND_URL);
        }

        // Reloads |url| in |browser| and returns the type of |function| there.
        String typeAfterReload(CefBrowser browser, String url, String function) throws Exception {
            // A round trip, so that the renderer has handled the new router.
            evaluate(browser, "'ready'");
            browser.reload();
            awaitItem(loads_, url);
            return evaluate(browser, "typeof window." + function);
        }

        private String evaluate(CefBrowser browser, String expression) throws Exception {
            String tag = "result" + ++evaluations_ + "=";
            browser.executeJavaScript("document.title='" + tag + "'+" + expression, "", 0);
            return awaitItem(titles_, tag).substring(tag.length());
        }

        // Returns the next item that starts with |prefix|.
        private static String awaitItem(BlockingQueue<String> queue, String prefix)
                throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (true) {
                String item = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                assertNotNull(item, "Timed out waiting for " + prefix);
                if (item.startsWith(prefix)) return item;
            }
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loads_.add(frame.getURL());
        }

        @Override
        public void onBeforeClose(CefBrowser browser) {
            if (browser == second_) {
                secondClosed_.countDown();
            } else {
                super.onBeforeClose(browser);
                firstClosed_.countDown();
            }
        }

        // Closes the second browser first: closing the first one disposes the client.
        void close() throws Exception {
            if (second_ != null) {
                SwingUtilities.invokeAndWait(() -> {
                    second_.setCloseAllowed();
                    second_.close(true);
                });
                assertTrue(secondClosed_.await(10, TimeUnit.SECONDS), "Second did not close");
                SwingUtilities.invokeAndWait(secondFrame_::dispose);
            }
            SwingUtilities.invokeAndWait(this::terminateTest);
            assertTrue(firstClosed_.await(10, TimeUnit.SECONDS), "First did not close");
            // The client finishes its cleanup on this thread, after the close event.
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }
}
