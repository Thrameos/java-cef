// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

// Tests closing a browser whose asynchronous creation has not finished.
@ExtendWith(TestSetupExtension.class)
class CloseDuringCreationTest {
    private void createAndClose(boolean closeBeforeCreated) throws Exception {
        CountDownLatch created = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        CefClient client = CefApp.getInstance().createClient();
        // The adapter's doClose() allows every close.
        client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
            @Override
            public void onAfterCreated(CefBrowser browser) {
                created.countDown();
            }

            @Override
            public void onBeforeClose(CefBrowser browser) {
                closed.countDown();
            }
        });

        CefBrowser browser = client.createBrowser("about:blank", true /* useOSR */, false);
        if (closeBeforeCreated) {
            // Creation finishes on the event thread. Hold that thread so that the
            // close always comes first.
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            SwingUtilities.invokeLater(() -> {
                held.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                }
            });
            assertTrue(held.await(20, TimeUnit.SECONDS), "event thread is blocked");
            browser.createImmediately();
            browser.close(true);
            release.countDown();
        } else {
            browser.createImmediately();
        }
        try {
            assertTrue(created.await(20, TimeUnit.SECONDS), "browser was not created");
            if (!closeBeforeCreated) browser.close(true);
            assertTrue(closed.await(10, TimeUnit.SECONDS), "browser did not close");
        } finally {
            if (created.getCount() == 0 && closed.getCount() != 0) {
                // Close the browser even though close(true) no longer works, so that
                // CEF can shut down and the failure is reported.
                browser.executeJavaScript("window.close()", "", 0);
                assertTrue(closed.await(10, TimeUnit.SECONDS), "cleanup failed");
            }
            client.dispose();
        }
    }

    @Test
    void closeAfterCreated() throws Exception {
        createAndClose(false);
    }

    @Test
    void closeBeforeCreated() throws Exception {
        createAndClose(true);
    }
}
