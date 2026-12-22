// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefMessageRouter;
import org.cef.browser.CefMessageRouter.CefMessageRouterConfig;
import org.cef.callback.CefQueryCallback;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefMessageRouterHandler;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Removing the message router of one client must not affect other clients.
@ExtendWith(TestSetupExtension.class)
class MessageRouterTwoClientsTest {
    private static final String URL = "https://jcef.test/two-clients.html";

    @Test
    void routerSurvivesRemovalInOtherClient() throws Exception {
        runTest("sharedNameQuery", true);
    }

    @Test
    void bothClientsKeepTheirRouters() throws Exception {
        runTest("sharedNameControl", false);
    }

    private void runTest(String function, boolean remove) throws Exception {
        CefMessageRouterHandler handler = new ReplyHandler("reply");
        CefMessageRouter otherRouter = CefMessageRouter.create(config(function));
        CefMessageRouter router = CefMessageRouter.create(config(function), handler);
        CefClient other = CefApp.getInstance().createClient();
        Page page = Page.create();
        try {
            other.addMessageRouter(otherRouter);
            page.client().addMessageRouter(router);
            if (remove) other.removeMessageRouter(otherRouter);

            page.open(URL);
            try {
                assertEquals("function", page.evaluate("typeof window." + function));
                assertEquals("reply", page.ask(function, "request"));
            } finally {
                page.close();
            }
        } finally {
            other.dispose();
            router.removeHandler(handler);
            router.dispose();
            otherRouter.dispose();
        }
    }

    private static CefMessageRouterConfig config(String function) {
        return new CefMessageRouterConfig(function, function + "Cancel");
    }

    private static final class ReplyHandler extends CefMessageRouterHandlerAdapter {
        private final String reply_;

        ReplyHandler(String reply) {
            reply_ = reply;
        }

        @Override
        public boolean onQuery(CefBrowser browser, CefFrame frame, long queryId, String request,
                boolean persistent, CefQueryCallback callback) {
            callback.success(reply_);
            return true;
        }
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
            addResource(URL, "<html></html>", "text/html");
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

        // Sends |request| to |function| and returns the answer.
        String ask(String function, String request) throws Exception {
            return evaluate("new Promise((ok,bad)=>window." + function + "({request:'" + request
                    + "',onSuccess:ok,onFailure:code=>bad(code)}))");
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
