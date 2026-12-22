// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.callback.CefAuthCallback;
import org.cef.callback.CefNativeAdapter;
import org.cef.callback.CefURLRequestClient;
import org.cef.network.CefRequest;
import org.cef.network.CefURLRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

// Verify that a URL request can be used from its first callback.
@ExtendWith(TestSetupExtension.class)
class CefURLRequestCallbackTest {
    // No handler exists for this scheme, so requests fail without network access.
    private static final String UNKNOWN_SCHEME_URL = "jcef-unknown-scheme://url-request.test/";
    private static final long TIMEOUT_SECONDS = 10;

    private static class Client extends CefNativeAdapter implements CefURLRequestClient {
        final CountDownLatch complete = new CountDownLatch(1);
        volatile CefURLRequest.Status status;

        @Override
        public void onRequestComplete(CefURLRequest request) {
            status = request.getRequestStatus();
            complete.countDown();
        }

        @Override
        public void onUploadProgress(CefURLRequest request, int current, int total) {}

        @Override
        public void onDownloadProgress(CefURLRequest request, int current, int total) {}

        @Override
        public void onDownloadData(CefURLRequest request, byte[] data, int dataLength) {}

        @Override
        public boolean getAuthCredentials(boolean isProxy, String host, int port, String realm,
                String scheme, CefAuthCallback callback) {
            return false;
        }
    }

    private static CefRequest createRequest() {
        CefRequest request = CefRequest.create();
        request.setURL(UNKNOWN_SCHEME_URL);
        request.setMethod("GET");
        return request;
    }

    @Test
    void requestCanBeQueriedBeforeCreateReturns() throws InterruptedException {
        // The request completes on the UI thread, possibly before create()
        // returns on this thread. Keep all processors busy so that this thread
        // is often descheduled in create(), and repeat to hit that order.
        AtomicBoolean stop = new AtomicBoolean();
        List<Thread> busyThreads = new ArrayList<>();
        for (int i = 0; i < 2 * Runtime.getRuntime().availableProcessors(); ++i) {
            Thread thread = new Thread(() -> {
                while (!stop.get()) Thread.onSpinWait();
            });
            thread.setDaemon(true);
            busyThreads.add(thread);
            thread.start();
        }
        try {
            for (int i = 0; i < 1000; ++i) {
                Client client = new Client();
                assertNotNull(CefURLRequest.create(createRequest(), client));
                assertTrue(client.complete.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                assertEquals(CefURLRequest.Status.UR_FAILED, client.status, "request " + i);
            }
        } finally {
            stop.set(true);
            for (Thread thread : busyThreads) thread.join();
        }
    }

    @Test
    void failedCreateReturnsNull() {
        CefRequest request = createRequest();
        request.setURL("not a url");
        assertNull(CefURLRequest.create(request, new Client()));
    }
}
