// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefCallback;
import org.cef.callback.CefResourceReadCallback;
import org.cef.callback.CefResourceSkipCallback;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefResourceHandler;
import org.cef.handler.CefResourceHandlerAdapter;
import org.cef.misc.BoolRef;
import org.cef.misc.IntRef;
import org.cef.misc.LongRef;
import org.cef.misc.StringRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

// Exercise CefResourceHandler's open()/read()/skip() API and redirects.
@ExtendWith(TestSetupExtension.class)
class ResourceHandlerTest {
    private static final String PAGE_URL = "https://jcef.test/resource-handler.html";
    private static final String DATA_URL = "https://jcef.test/data.bin";
    private static final String DATA = "0123456789ABCDEF";
    private static final long TIMEOUT_SECONDS = 10;

    // Fetches DATA_URL in full and from byte 10 onwards, then reports both bodies.
    private static final String FETCH_SCRIPT = "const get=range=>fetch('" + DATA_URL + "',"
            + "range?{headers:{Range:'bytes='+range}}:{}).then(r=>r.text());"
            + "Promise.all([get(''),get('10-')])"
            + ".then(r=>document.title='done:'+r.join('|'),"
            + "e=>document.title='done:error '+e.name);";

    private static final class ResourceFrame extends TestFrame implements AutoCloseable {
        final CompletableFuture<String> result = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        final List<String> redirects = new CopyOnWriteArrayList<>();
        private final Map<String, Supplier<CefResourceHandler>> handlers_;
        private final String redirectOverride_;

        ResourceFrame(String startUrl, Map<String, String> pages,
                Map<String, Supplier<CefResourceHandler>> handlers, String redirectOverride) {
            handlers_ = handlers;
            redirectOverride_ = redirectOverride;
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if (title.startsWith("done:")) result.complete(title.substring(5));
                }
            });
            for (Map.Entry<String, String> page : pages.entrySet())
                addResource(page.getKey(), page.getValue(), "text/html");
            createBrowser(startUrl, true /* useOSR */);
        }

        @Override
        public CefResourceHandler getResourceHandler(
                CefBrowser browser, CefFrame frame, CefRequest request) {
            Supplier<CefResourceHandler> handler = handlers_.get(request.getURL());
            if (handler != null) return handler.get();
            return super.getResourceHandler(browser, frame, request);
        }

        @Override
        public void onResourceRedirect(CefBrowser browser, CefFrame frame, CefRequest request,
                CefResponse response, StringRef newUrl) {
            redirects.add(request.getURL() + " -> " + newUrl.get());
            if (redirectOverride_ != null) newUrl.set(redirectOverride_);
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        @Override
        public void close() throws Exception {
            try {
                SwingUtilities.invokeAndWait(this::terminateTest);
                closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } finally {
                SwingUtilities.invokeAndWait(this::dispose);
            }
        }
    }

    private static ResourceFrame open(String startUrl, Map<String, String> pages,
            Map<String, Supplier<CefResourceHandler>> handlers, String redirectOverride)
            throws Exception {
        AtomicReference<ResourceFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(
                () -> frame.set(new ResourceFrame(startUrl, pages, handlers, redirectOverride)));
        return frame.get();
    }

    private static String runFetchPage(Supplier<CefResourceHandler> handler) throws Exception {
        Map<String, String> pages = new HashMap<>();
        pages.put(PAGE_URL, "<html><body><script>" + FETCH_SCRIPT + "</script></body></html>");
        Map<String, Supplier<CefResourceHandler>> handlers = new HashMap<>();
        handlers.put(DATA_URL, handler);
        try (ResourceFrame frame = open(PAGE_URL, pages, handlers, null)) {
            return frame.result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
    }

    // Serves DATA through open()/read()/skip(), recording each call. The legacy
    // processRequest() and readResponse() methods must not be used.
    private static class DataHandler implements CefResourceHandler {
        final List<String> calls;
        volatile int offset_ = 0;

        DataHandler(List<String> calls) {
            this.calls = calls;
        }

        @Override
        public boolean processRequest(CefRequest request, CefCallback callback) {
            calls.add("processRequest");
            return false;
        }

        @Override
        public boolean open(CefRequest request, BoolRef handleRequest, CefCallback callback) {
            calls.add("open");
            handleRequest.set(true);
            return true;
        }

        @Override
        public void getResponseHeaders(
                CefResponse response, IntRef responseLength, StringRef redirectUrl) {
            response.setMimeType("text/plain");
            response.setStatus(200);
            responseLength.set(DATA.length() - offset_);
        }

        @Override
        public boolean readResponse(
                byte[] dataOut, int bytesToRead, IntRef bytesRead, CefCallback callback) {
            calls.add("readResponse");
            return false;
        }

        // Copies the next chunk of DATA into |dataOut|. Returns the number of bytes.
        int copy(byte[] dataOut, int bytesToRead) {
            byte[] remaining = DATA.substring(offset_).getBytes(StandardCharsets.US_ASCII);
            int count = Math.min(remaining.length, bytesToRead);
            System.arraycopy(remaining, 0, dataOut, 0, count);
            offset_ += count;
            return count;
        }

        @Override
        public boolean read(byte[] dataOut, int bytesToRead, IntRef bytesRead,
                CefResourceReadCallback callback) {
            int count = copy(dataOut, bytesToRead);
            bytesRead.set(count);
            return count > 0;
        }

        @Override
        public boolean skip(
                long bytesToSkip, LongRef bytesSkipped, CefResourceSkipCallback callback) {
            calls.add("skip " + bytesToSkip);
            int count = (int) Math.min(bytesToSkip, DATA.length() - offset_);
            offset_ += count;
            bytesSkipped.set(count);
            return true;
        }

        @Override
        public void cancel() {}
    }

    @Test
    void openReadAndSkipServeFullAndRangeRequests() throws Exception {
        List<String> calls = new CopyOnWriteArrayList<>();
        assertEquals(DATA + "|ABCDEF", runFetchPage(() -> new DataHandler(calls)));
        assertEquals(3, calls.size(), calls.toString());
        assertEquals(2, calls.stream().filter("open" ::equals).count(), calls.toString());
        assertEquals(1, calls.stream().filter("skip 10" ::equals).count(), calls.toString());
    }

    @Test
    void readAndSkipCanCompleteAsynchronously() throws Exception {
        List<String> calls = new CopyOnWriteArrayList<>();
        assertEquals(DATA + "|ABCDEF", runFetchPage(() -> new DataHandler(calls) {
            @Override
            public boolean read(byte[] dataOut, int bytesToRead, IntRef bytesRead,
                    CefResourceReadCallback callback) {
                bytesRead.set(0);
                if (offset_ == DATA.length()) return false;
                // Deliver the data later from another thread.
                CompletableFuture.runAsync(() -> callback.Continue(copy(dataOut, bytesToRead)));
                return true;
            }

            @Override
            public boolean skip(
                    long bytesToSkip, LongRef bytesSkipped, CefResourceSkipCallback callback) {
                calls.add("skip " + bytesToSkip);
                bytesSkipped.set(0);
                CompletableFuture.runAsync(() -> {
                    offset_ += (int) bytesToSkip;
                    callback.Continue(bytesToSkip);
                });
                return true;
            }
        }));
        assertEquals(3, calls.size(), calls.toString());
        assertEquals(1, calls.stream().filter("skip 10" ::equals).count(), calls.toString());
    }

    @Test
    void negativeReadResultFailsRequest() throws Exception {
        List<String> calls = new CopyOnWriteArrayList<>();
        assertEquals("error TypeError", runFetchPage(() -> new DataHandler(calls) {
            @Override
            public boolean read(byte[] dataOut, int bytesToRead, IntRef bytesRead,
                    CefResourceReadCallback callback) {
                calls.add("read");
                bytesRead.set(-2); // ERR_FAILED
                return false;
            }
        }));
        assertTrue(calls.contains("open") && calls.contains("read"), calls.toString());
    }

    private static final String REDIRECT_URL = "https://jcef.test/redirect.html";
    private static final String TARGET_URL = "https://jcef.test/target.html";
    private static final String OVERRIDE_URL = "https://jcef.test/override.html";

    private static List<String> runRedirect(String redirectOverride, String expectedUrl)
            throws Exception {
        String page = "<html><body><script>document.title='done:'+location.href;"
                + "</script></body></html>";
        Map<String, String> pages = new HashMap<>();
        pages.put(TARGET_URL, page);
        pages.put(OVERRIDE_URL, page);
        Map<String, Supplier<CefResourceHandler>> handlers = new HashMap<>();
        handlers.put(REDIRECT_URL, () -> new CefResourceHandlerAdapter() {
            @Override
            public boolean open(CefRequest request, BoolRef handleRequest, CefCallback callback) {
                handleRequest.set(true);
                return true;
            }

            @Override
            public void getResponseHeaders(
                    CefResponse response, IntRef responseLength, StringRef redirectUrl) {
                responseLength.set(0);
                redirectUrl.set(TARGET_URL);
            }
        });
        try (ResourceFrame frame = open(REDIRECT_URL, pages, handlers, redirectOverride)) {
            assertEquals(expectedUrl, frame.result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            return frame.redirects;
        }
    }

    @Test
    void handlerRedirectIsReportedAndFollowed() throws Exception {
        List<String> redirects = runRedirect(null, TARGET_URL);
        assertEquals(List.of(REDIRECT_URL + " -> " + TARGET_URL), redirects);
    }

    @Test
    void onResourceRedirectCanChangeTarget() throws Exception {
        List<String> redirects = runRedirect(OVERRIDE_URL, OVERRIDE_URL);
        assertEquals(List.of(REDIRECT_URL + " -> " + TARGET_URL), redirects);
    }
}
