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

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// A router that is added while a page is open must stay available when the
// browser moves on to another page.
@ExtendWith(TestSetupExtension.class)
class MessageRouterNavigationTest {
    private static final String START_URL = "https://first.test/start.html";
    private static final String SAME_SITE_URL = "https://first.test/next.html";
    private static final String OTHER_SITE_URL = "https://second.test/next.html";

    @Test
    void addedRouterIsAvailableOnOtherSite() throws Exception {
        runTest("otherSite", OTHER_SITE_URL);
    }

    @Test
    void addedRouterIsAvailableOnSameSite() throws Exception {
        runTest("sameSite", SAME_SITE_URL);
    }

    private void runTest(String prefix, String nextURL) throws Exception {
        CefMessageRouter early = create(prefix + "Early");
        CefMessageRouter late = create(prefix + "Late");
        Page page = Page.create();
        try {
            page.client().addMessageRouter(early);
            page.open(START_URL);
            try {
                page.client().addMessageRouter(late);
                // A round trip, so that the renderer has handled the new router.
                assertEquals("ready", page.evaluate("'ready'"));
                page.navigate(nextURL);
                assertEquals("function", page.evaluate("typeof window." + prefix + "Early"));
                assertEquals("function", page.evaluate("typeof window." + prefix + "Late"),
                        "The router that was added later is missing");
            } finally {
                page.close();
            }
        } finally {
            early.dispose();
            late.dispose();
        }
    }

    private static CefMessageRouter create(String function) {
        return CefMessageRouter.create(new CefMessageRouterConfig(function, function + "Cancel"));
    }

    // A window with one browser. Scripts report their result through the title.
    private static final class Page extends TestFrame {
        private final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> loads_ = new LinkedBlockingQueue<>();
        private final CountDownLatch closed_ = new CountDownLatch(1);
        private int evaluations_ = 0;

        static Page create() throws Exception {
            AtomicReference<Page> page = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> page.set(new Page()));
            return page.get();
        }

        @Override
        protected void setupTest() {
            addResource(START_URL, "<html></html>", "text/html");
            addResource(SAME_SITE_URL, "<html></html>", "text/html");
            addResource(OTHER_SITE_URL, "<html></html>", "text/html");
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

        void open(String url) throws Exception {
            SwingUtilities.invokeAndWait(() -> createBrowser(url));
            awaitItem(loads_, url);
        }

        void navigate(String url) throws Exception {
            browser_.loadURL(url);
            awaitItem(loads_, url);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loads_.add(frame.getURL());
        }

        // Returns the value of |expression|, or of the promise it returns.
        String evaluate(String expression) throws Exception {
            String tag = "result" + ++evaluations_ + "=";
            browser_.executeJavaScript("(async()=>" + expression + ")().then(v=>document.title='"
                            + tag + "'+v,e=>document.title='" + tag + "error '+e)",
                    "", 0);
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
        protected void cleanupTest() {
            super.cleanupTest();
            closed_.countDown();
        }

        void close() throws Exception {
            SwingUtilities.invokeAndWait(this::terminateTest);
            assertTrue(closed_.await(10, TimeUnit.SECONDS), "The browser did not close");
            // The client finishes its cleanup on this thread, after the close event.
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }
}
