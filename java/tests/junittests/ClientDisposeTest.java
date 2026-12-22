// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

// Tests CefClient.dispose() while browsers are open.
@ExtendWith(TestSetupExtension.class)
class ClientDisposeTest {
    private void disposeWithOpenBrowsers(int count) throws Exception {
        CountDownLatch created = new CountDownLatch(count);
        CountDownLatch closed = new CountDownLatch(count);
        Set<CefBrowser> open = ConcurrentHashMap.newKeySet();
        CefClient client = CefApp.getInstance().createClient();
        // The adapter's doClose() allows every close.
        client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
            @Override
            public void onAfterCreated(CefBrowser browser) {
                open.add(browser);
                created.countDown();
            }

            @Override
            public void onBeforeClose(CefBrowser browser) {
                open.remove(browser);
                closed.countDown();
            }
        });
        for (int i = 0; i < count; ++i) {
            client.createBrowser("about:blank", true /* useOSR */, false).createImmediately();
        }
        assertTrue(created.await(30, TimeUnit.SECONDS), "browsers were not created");

        Throwable[] error = {null};
        boolean allClosed;
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    client.dispose();
                } catch (Throwable t) {
                    error[0] = t;
                }
            });
            allClosed = closed.await(10, TimeUnit.SECONDS);
        } finally {
            // Close what dispose() left open, so that CEF can shut down.
            for (CefBrowser browser : open) browser.close(true);
            assertTrue(closed.await(10, TimeUnit.SECONDS), "cleanup did not close the browsers");
        }
        if (error[0] != null) error[0].printStackTrace();
        assertNull(error[0], "dispose() threw");
        assertTrue(allClosed, "dispose() left browsers open");
    }

    @Test
    void disposeClosesOneBrowser() throws Exception {
        disposeWithOpenBrowsers(1);
    }

    @Test
    void disposeClosesAllBrowsers() throws Exception {
        disposeWithOpenBrowsers(3);
    }
}
