// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefCallback;
import org.cef.callback.CefResourceReadCallback;
import org.cef.handler.CefResourceHandler;
import org.cef.handler.CefResourceHandlerAdapter;
import org.cef.misc.BoolRef;
import org.cef.misc.IntRef;
import org.cef.misc.StringRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.cef.network.CefURLRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

// A request must end if the application loses the callback that it needs to
// continue the request.
@ExtendWith(TestSetupExtension.class)
class DroppedReadCallbackTest {
    private static final String TEST_URL = "https://dropped-read.test/test.html";

    // Promises an answer for later in open() or read(), but keeps only a weak
    // reference to the callback.
    private static class DroppingHandler extends CefResourceHandlerAdapter {
        private final boolean dropInOpen_;
        private final AtomicReference<WeakReference<Object>> dropped_;

        DroppingHandler(boolean dropInOpen, AtomicReference<WeakReference<Object>> dropped) {
            dropInOpen_ = dropInOpen;
            dropped_ = dropped;
        }

        @Override
        public boolean open(CefRequest request, BoolRef handleRequest, CefCallback callback) {
            handleRequest.set(!dropInOpen_);
            if (dropInOpen_) dropped_.set(new WeakReference<>(callback));
            return true;
        }

        @Override
        public void getResponseHeaders(
                CefResponse response, IntRef responseLength, StringRef redirectUrl) {
            response.setMimeType("text/html");
            response.setStatus(200);
            responseLength.set(-1);
        }

        @Override
        public boolean read(byte[] dataOut, int bytesToRead, IntRef bytesRead,
                CefResourceReadCallback callback) {
            bytesRead.set(0);
            dropped_.set(new WeakReference<>(callback));
            return true;
        }
    }

    private static void checkRequestEnds(boolean dropInOpen) throws Exception {
        AtomicReference<WeakReference<Object>> dropped = new AtomicReference<>();
        CountDownLatch completed = new CountDownLatch(1);
        TestFrame frame = new TestFrame() {
            @Override
            protected void setupTest() {
                createBrowser(TEST_URL, true /* useOSR */);
            }

            @Override
            public CefResourceHandler getResourceHandler(
                    CefBrowser browser, CefFrame frame, CefRequest request) {
                return TEST_URL.equals(request.getURL()) ? new DroppingHandler(dropInOpen, dropped)
                                                         : null;
            }

            @Override
            public void onResourceLoadComplete(CefBrowser browser, CefFrame frame,
                    CefRequest request, CefResponse response, CefURLRequest.Status status,
                    long receivedContentLength) {
                if (TEST_URL.equals(request.getURL())) completed.countDown();
            }
        };
        try {
            for (int i = 0; i < 200 && dropped.get() == null; ++i) Thread.sleep(50);
            assertNotNull(dropped.get(), "The handler was not called");
            boolean ended = false;
            for (int i = 0; i < 50 && !ended; ++i) {
                System.gc();
                System.runFinalization();
                ended = completed.await(100, TimeUnit.MILLISECONDS);
            }
            assertTrue(dropped.get().get() == null, "The callback was not garbage collected");
            assertTrue(ended, "The callback is gone, but the request did not end");
        } finally {
            frame.terminateTest();
            frame.awaitCompletion();
        }
    }

    // Control: the callback of open() cancels the request when it is finalized.
    @Test
    void droppedOpenCallbackEndsRequest() throws Exception {
        checkRequestEnds(true);
    }

    @Test
    void droppedReadCallbackEndsRequest() throws Exception {
        checkRequestEnds(false);
    }
}
