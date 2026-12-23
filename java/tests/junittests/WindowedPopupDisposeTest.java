// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefResourceRequestHandler;
import org.cef.misc.BoolRef;
import org.cef.network.CefRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// CefClient.dispose() must also close the popups of its browsers.
@ExtendWith(TestSetupExtension.class)
class WindowedPopupDisposeTest {
    private static final String TEST_URL = "https://popup-opener.test/";

    private static class OpenerFrame extends TestFrame {
        final CountDownLatch loaded_ = new CountDownLatch(1);
        final CountDownLatch closed_ = new CountDownLatch(1);

        OpenerFrame() {
            addResource(TEST_URL, "<html><body>Opener</body></html>", "text/html");
            createBrowser(TEST_URL, false /* useOSR */);
        }

        @Override
        public void onAfterCreated(CefBrowser browser) {
            System.out.println("onAfterCreated " + (browser == browser_ ? "own" : "other"));
        }

        @Override
        public boolean onBeforePopup(
                CefBrowser browser, CefFrame frame, String target_url, String target_frame_name) {
            System.out.println("onBeforePopup");
            return false;
        }

        @Override
        public void onBeforeClose(CefBrowser browser) {
            System.out.println("onBeforeClose " + (browser == browser_ ? "own" : "other"));
            closed_.countDown();
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (browser == browser_) loaded_.countDown();
        }

        @Override
        public CefResourceRequestHandler getResourceRequestHandler(CefBrowser browser,
                CefFrame frame, CefRequest request, boolean isNavigation, boolean isDownload,
                String requestInitiator, BoolRef disableDefaultHandling) {
            // The popup comes from the test server.
            if (request.getURL().startsWith("http://127.0.0.1:")) return null;
            return super.getResourceRequestHandler(browser, frame, request, isNavigation,
                    isDownload, requestInitiator, disableDefaultHandling);
        }
    }

    @Test
    void disposeClientWithPopup() throws Exception {
        // The popup requests /ping every 100 ms for as long as it exists, and
        // closes itself when |close| is set.
        Semaphore pings = new Semaphore(0);
        AtomicBoolean close = new AtomicBoolean();
        HttpServer server =
                HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            boolean ping = exchange.getRequestURI().getPath().equals("/ping");
            String page = "<title>Popup</title><script>setInterval(() => fetch('/ping')"
                    + ".then(r => r.text()).then(t => { if (t == 'close') close(); }), 100);"
                    + "</script>";
            byte[] body = (ping ? (close.get() ? "close" : "open") : page)
                                  .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
            if (ping) pings.release();
        });
        server.start();
        try {
            AtomicReference<OpenerFrame> ref = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> ref.set(new OpenerFrame()));
            OpenerFrame frame = ref.get();
            assertTrue(frame.loaded_.await(10, TimeUnit.SECONDS), "The page did not load");
            // Open the popup as if the user clicked a link.
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            frame.browser_.getDevToolsClient()
                    .executeDevToolsMethod("Runtime.evaluate",
                            "{\"userGesture\":true,\"expression\":\"window.open('" + url
                                    + "', 'popup', 'width=300,height=200')\"}")
                    .get(10, TimeUnit.SECONDS);
            assertTrue(pings.tryAcquire(5, 10, TimeUnit.SECONDS), "The popup did not open");

            frame.browser_.setCloseAllowed();
            frame.client_.dispose();
            assertTrue(frame.closed_.await(10, TimeUnit.SECONDS), "The opener did not close");
            SwingUtilities.invokeAndWait(frame::dispose);
            // Give the popup time to close, then listen again.
            Thread.sleep(1000);
            pings.drainPermits();
            assertFalse(pings.tryAcquire(5, 3, TimeUnit.SECONDS),
                    "The popup is still open after CefClient.dispose()");
        } finally {
            // CEF must not shut down while the popup exists.
            close.set(true);
            for (int i = 0; i < 20 && pings.tryAcquire(1, TimeUnit.SECONDS); i++)
                pings.drainPermits();
            server.stop(0);
        }
    }
}
