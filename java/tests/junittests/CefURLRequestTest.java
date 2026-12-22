// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.callback.CefAuthCallback;
import org.cef.callback.CefCallback;
import org.cef.callback.CefNativeAdapter;
import org.cef.callback.CefURLRequestClient;
import org.cef.handler.CefLoadHandler.ErrorCode;
import org.cef.handler.CefResourceHandlerAdapter;
import org.cef.misc.IntRef;
import org.cef.misc.StringRef;
import org.cef.network.CefPostData;
import org.cef.network.CefPostDataElement;
import org.cef.network.CefRequest;
import org.cef.network.CefRequest.CefUrlRequestFlags;
import org.cef.network.CefResponse;
import org.cef.network.CefURLRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

// Exercise browser-independent URL requests.
@ExtendWith(TestSetupExtension.class)
class CefURLRequestTest {
    private static final String DOMAIN = "url-request.test";
    private static final byte[] CONTENT = "url-request-content".getBytes(StandardCharsets.UTF_8);

    // No handler exists for this scheme, so requests fail without network access.
    private static final String UNKNOWN_SCHEME_URL = "jcef-unknown-scheme://url-request.test/";
    private static final byte[] UPLOAD = "upload-data".getBytes(StandardCharsets.UTF_8);
    private static final long TIMEOUT_SECONDS = 10;

    private static class FixedContentHandler extends CefResourceHandlerAdapter {
        private int offset_ = 0;

        @Override
        public boolean processRequest(CefRequest request, CefCallback callback) {
            callback.Continue();
            return true;
        }

        @Override
        public void getResponseHeaders(
                CefResponse response, IntRef responseLength, StringRef redirectUrl) {
            responseLength.set(CONTENT.length);
            response.setMimeType("application/octet-stream");
            response.setStatus(200);
        }

        @Override
        public boolean readResponse(
                byte[] dataOut, int bytesToRead, IntRef bytesRead, CefCallback callback) {
            if (offset_ >= CONTENT.length) return false;
            int length = Math.min(bytesToRead, CONTENT.length - offset_);
            System.arraycopy(CONTENT, offset_, dataOut, 0, length);
            offset_ += length;
            bytesRead.set(length);
            return true;
        }
    }

    private static class Client extends CefNativeAdapter implements CefURLRequestClient {
        final CountDownLatch complete = new CountDownLatch(1);
        final ByteArrayOutputStream received = new ByteArrayOutputStream();

        @Override
        public void onRequestComplete(CefURLRequest request) {
            complete.countDown();
        }

        @Override
        public void onUploadProgress(CefURLRequest request, int current, int total) {}

        @Override
        public void onDownloadProgress(CefURLRequest request, int current, int total) {}

        @Override
        public void onDownloadData(CefURLRequest request, byte[] data, int dataLength) {
            received.write(data, 0, dataLength);
        }

        @Override
        public boolean getAuthCredentials(boolean isProxy, String host, int port, String realm,
                String scheme, CefAuthCallback callback) {
            return false;
        }
    }

    // Records the request state when the request completes, then disposes it on
    // the thread that created it.
    private static class CompletionClient extends CefNativeAdapter implements CefURLRequestClient {
        final BlockingQueue<CefURLRequest> completed = new LinkedBlockingQueue<>();
        final List<String> events = new CopyOnWriteArrayList<>();
        volatile CefURLRequest.Status status;
        volatile ErrorCode error;
        volatile CefResponse response;

        @Override
        public void onRequestComplete(CefURLRequest request) {
            status = request.getRequestStatus();
            error = request.getRequestError();
            response = request.getResponse();
            completed.add(request);
            request.dispose();
        }

        @Override
        public void onUploadProgress(CefURLRequest request, int current, int total) {
            events.add("upload " + current + "/" + total);
        }

        @Override
        public void onDownloadProgress(CefURLRequest request, int current, int total) {
            events.add("download");
        }

        @Override
        public void onDownloadData(CefURLRequest request, byte[] data, int dataLength) {
            events.add("data");
        }

        @Override
        public boolean getAuthCredentials(boolean isProxy, String host, int port, String realm,
                String scheme, CefAuthCallback callback) {
            events.add("auth");
            return false;
        }

        CefURLRequest awaitComplete() throws InterruptedException {
            CefURLRequest request = completed.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(request, "onRequestComplete was not called");
            return request;
        }
    }

    private static CefRequest createRequest(String url) {
        CefRequest request = CefRequest.create();
        request.setURL(url);
        request.setMethod("GET");
        return request;
    }

    @Test
    void schemeHandlerFactoryServesRequestWithoutFrame() throws InterruptedException {
        // CEF calls the factory with a null browser and frame for this request.
        CefApp.getInstance().registerSchemeHandlerFactory("https", DOMAIN,
                (browser, frame, schemeName, request) -> new FixedContentHandler());
        try {
            CefRequest request = CefRequest.create();
            request.setURL("https://" + DOMAIN + "/data.bin");
            request.setMethod("GET");
            Client client = new Client();
            CefURLRequest urlRequest = CefURLRequest.create(request, client);
            assertTrue(client.complete.await(15, TimeUnit.SECONDS));
            assertEquals(CefURLRequest.Status.UR_SUCCESS, urlRequest.getRequestStatus());
            assertEquals(new String(CONTENT, StandardCharsets.UTF_8),
                    client.received.toString(StandardCharsets.UTF_8));
            urlRequest.dispose();
        } finally {
            CefApp.getInstance().clearSchemeHandlerFactories();
        }
    }

    @Test
    void unknownSchemeRequestFails() throws Exception {
        CefRequest request = createRequest(UNKNOWN_SCHEME_URL);
        CompletionClient client = new CompletionClient();
        CefURLRequest urlRequest = CefURLRequest.create(request, client);
        assertNotNull(urlRequest);
        assertSame(request, urlRequest.getRequest());
        assertSame(client, urlRequest.getClient());
        assertTrue(request.isReadOnly());

        assertSame(urlRequest, client.awaitComplete());
        assertEquals(List.of(), client.events);
        assertEquals(CefURLRequest.Status.UR_FAILED, client.status);
        assertEquals(ErrorCode.ERR_UNKNOWN_URL_SCHEME, client.error);
        CefResponse response = client.response;
        assertTrue(response.isReadOnly());
        assertEquals(ErrorCode.ERR_UNKNOWN_URL_SCHEME, response.getError());
        assertEquals(0, response.getStatus());
        response.dispose();
    }

    @Test
    void invalidUrlIsRejected() {
        assertNull(CefURLRequest.create(createRequest("not a url"), new CompletionClient()));
    }

    @Test
    void sharedClientReceivesEachRequest() throws Exception {
        CompletionClient client = new CompletionClient();
        CefURLRequest first = CefURLRequest.create(createRequest(UNKNOWN_SCHEME_URL), client);
        assertSame(first, client.awaitComplete());
        CefURLRequest second = CefURLRequest.create(createRequest(UNKNOWN_SCHEME_URL), client);
        assertSame(second, client.awaitComplete());
    }

    @Test
    void canceledRequestCanBeQueriedFromCallback() throws Exception {
        CompletionClient canceled = new CompletionClient();
        CompletableFuture<CefURLRequest> created = new CompletableFuture<>();
        CompletionClient first = new CompletionClient() {
            @Override
            public void onRequestComplete(CefURLRequest request) {
                // Client callbacks run on the thread that created the request,
                // so this request is still pending when canceled.
                CefURLRequest pending =
                        CefURLRequest.create(createRequest(UNKNOWN_SCHEME_URL), canceled);
                created.complete(pending);
                pending.cancel();
                super.onRequestComplete(request);
            }
        };
        CefURLRequest.create(createRequest(UNKNOWN_SCHEME_URL), first);
        first.awaitComplete();

        assertSame(created.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), canceled.awaitComplete());
        assertEquals(CefURLRequest.Status.UR_CANCELED, canceled.status);
        assertEquals(ErrorCode.ERR_ABORTED, canceled.error);
    }

    @Test
    void completedRequestCanBeDisposedOnAnyThread() throws Exception {
        // CEF's OnComplete() holds its own reference to the request while the
        // Java callback runs. If this thread releases first, CEF drops the last
        // reference on the UI thread and nothing fails. Repeat so that this
        // thread releases the last reference at least once.
        for (int i = 0; i < 20; ++i) {
            Client client = new Client();
            CefURLRequest request = CefURLRequest.create(createRequest(UNKNOWN_SCHEME_URL), client);
            assertTrue(client.complete.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            // This thread did not create the native request.
            request.dispose();
            assertNull(request.getRequestStatus());
        }
    }

    @Test
    void uploadProgressAndNoDownloadDataFlags() throws Exception {
        CefApp.getInstance().registerSchemeHandlerFactory("https", DOMAIN,
                (browser, frame, schemeName, request) -> new FixedContentHandler());
        try {
            CefRequest request = createRequest("https://" + DOMAIN + "/upload");
            request.setMethod("POST");
            request.setFlags(CefUrlRequestFlags.UR_FLAG_REPORT_UPLOAD_PROGRESS
                    | CefUrlRequestFlags.UR_FLAG_NO_DOWNLOAD_DATA);
            CefPostDataElement element = CefPostDataElement.create();
            element.setToBytes(UPLOAD.length, UPLOAD);
            CefPostData postData = CefPostData.create();
            postData.addElement(element);
            request.setPostData(postData);

            CompletionClient client = new CompletionClient();
            CefURLRequest urlRequest = CefURLRequest.create(request, client);
            assertSame(urlRequest, client.awaitComplete());
            assertEquals(CefURLRequest.Status.UR_SUCCESS, client.status);
            // Upload progress reaches the whole body, and no data is delivered.
            List<String> events = client.events;
            assertTrue(events.contains("upload " + UPLOAD.length + "/" + UPLOAD.length),
                    events.toString());
            assertFalse(events.contains("data"), events.toString());
        } finally {
            CefApp.getInstance().clearSchemeHandlerFactories();
        }
    }
}
