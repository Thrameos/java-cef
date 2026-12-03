// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefResourceHandler;
import org.cef.network.CefPostData;
import org.cef.network.CefPostDataElement;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Vector;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Exercise request content and empty or null arguments to request and response
// setters.
@ExtendWith(TestSetupExtension.class)
class CefRequestTest {
    private static final String URL = "https://request.test/";

    private static final class PostFrame extends TestFrame {
        static final String PAGE_URL = "https://jcef.test/post.html";
        static final String SUBMIT_URL = "https://jcef.test/submit";
        static final String BODY = "{\"name\":\"value\"}";
        final CompletableFuture<String> received = new CompletableFuture<>();
        final CompletableFuture<String> title = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();

        PostFrame() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if (title.equals("posted") || title.startsWith("FAIL:"))
                        PostFrame.this.title.complete(title);
                }
            });
            addResource(PAGE_URL,
                    "<html><body><script>fetch('" + SUBMIT_URL + "',{method:'POST',"
                            + "headers:{'Content-Type':'application/json'},body:'" + BODY
                            + "'}).then(()=>document.title='posted',e=>document.title='FAIL:'+e);"
                            + "</script></body></html>",
                    "text/html");
            addResource(SUBMIT_URL, "{}", "application/json");
            createBrowser(PAGE_URL, true /* useOSR */);
        }

        @Override
        public CefResourceHandler getResourceHandler(
                CefBrowser browser, CefFrame frame, CefRequest request) {
            if (request.getURL().equals(SUBMIT_URL)) {
                try {
                    received.complete(describe(request));
                } catch (Throwable error) {
                    received.completeExceptionally(error);
                }
            }
            return super.getResourceHandler(browser, frame, request);
        }

        // Returns the method, content type and the single body element's bytes.
        private static String describe(CefRequest request) {
            CefPostData postData = request.getPostData();
            assertNotNull(postData);
            Vector<CefPostDataElement> elements = new Vector<>();
            postData.getElements(elements);
            try {
                assertEquals(1, elements.size());
                CefPostDataElement element = elements.get(0);
                assertEquals(CefPostDataElement.Type.PDE_TYPE_BYTES, element.getType());
                byte[] bytes = new byte[element.getBytesCount()];
                assertEquals(bytes.length, element.getBytes(bytes.length, bytes));
                return request.getMethod() + " " + request.getHeaderByName("Content-Type") + " "
                        + new String(bytes, StandardCharsets.UTF_8);
            } finally {
                for (CefPostDataElement element : elements) element.dispose();
                postData.dispose();
            }
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }
    }

    @Test
    void fetchPostBodyIsVisibleToResourceHandler() throws Exception {
        AtomicReference<PostFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new PostFrame()));
        try {
            assertEquals("POST application/json " + PostFrame.BODY,
                    frame.get().received.get(10, TimeUnit.SECONDS));
            assertEquals("posted", frame.get().title.get(10, TimeUnit.SECONDS));
        } finally {
            SwingUtilities.invokeAndWait(frame.get()::terminateTest);
            frame.get().closed.get(10, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(frame.get()::dispose);
        }
    }

    @Test
    void emptyRequestArgumentsAreIgnored() {
        CefRequest request = CefRequest.create();
        request.setURL(URL);
        request.setMethod("POST");
        request.setHeaderByName("X-Test", "value", true);

        request.setURL("");
        request.setURL(null);
        request.setMethod("");
        request.setMethod(null);
        request.setHeaderByName("", "ignored", true);
        request.setHeaderByName(null, "ignored", true);
        HashMap<String, String> headers = new HashMap<>();
        headers.put("X-Test", "value");
        request.set("", "", null, headers);
        request.setPostData(null);
        assertEquals("", request.getHeaderByName(""));

        assertEquals(URL, request.getURL());
        assertEquals("POST", request.getMethod());
        assertEquals("value", request.getHeaderByName("X-Test"));
        request.dispose();
    }

    @Test
    void emptyResponseHeaderNameIsIgnored() {
        CefResponse response = CefResponse.create();
        response.setHeaderByName("X-Test", "value", true);
        response.setHeaderByName("", "ignored", true);
        response.setHeaderByName(null, "ignored", true);
        assertEquals("", response.getHeaderByName(""));
        assertEquals("value", response.getHeaderByName("X-Test"));
        response.dispose();
    }

    // A null string clears an optional value.
    @Test
    void nullOptionalStringsClearValues() {
        CefRequest request = CefRequest.create();
        request.setFirstPartyForCookies(URL);
        assertEquals(URL, request.getFirstPartyForCookies());
        request.setFirstPartyForCookies(null);
        assertEquals("", request.getFirstPartyForCookies());
        request.dispose();

        CefResponse response = CefResponse.create();
        response.setStatusText("Not Found");
        response.setMimeType("text/plain");
        assertEquals("Not Found", response.getStatusText());
        assertEquals("text/plain", response.getMimeType());
        response.setStatusText(null);
        response.setMimeType(null);
        assertEquals("", response.getStatusText());
        assertEquals("", response.getMimeType());
        response.dispose();
    }

    @Test
    void emptyPostDataFileNameIsIgnored() {
        CefPostDataElement element = CefPostDataElement.create();
        element.setToFile("");
        element.setToFile(null);
        assertEquals(CefPostDataElement.Type.PDE_TYPE_EMPTY, element.getType());
        element.dispose();
    }

    private static Map<String, String> headers(CefRequest request) {
        HashMap<String, String> headers = new HashMap<>();
        request.getHeaderMap(headers);
        return headers;
    }

    private static Map<String, String> headers(CefResponse response) {
        HashMap<String, String> headers = new HashMap<>();
        response.getHeaderMap(headers);
        return headers;
    }

    @Test
    void nullHeaderValueAndMapArguments() {
        CefRequest request = CefRequest.create();
        request.setHeaderByName("X-Test", "value", true);
        assertEquals(Map.of("X-Test", "value"), headers(request));
        // A null value keeps the header with an empty value.
        request.setHeaderByName("X-Test", null, true);
        assertEquals(Map.of("X-Test", ""), headers(request));
        request.setHeaderMap(null);
        assertEquals(Map.of(), headers(request));

        request.setHeaderByName("X-Test", "value", true);
        request.set(URL, "GET", null, null);
        assertEquals(Map.of(), headers(request));
        assertEquals(URL, request.getURL());
        assertEquals("GET", request.getMethod());
        request.dispose();

        CefResponse response = CefResponse.create();
        response.setHeaderByName("X-Test", "value", true);
        assertEquals(Map.of("X-Test", "value"), headers(response));
        response.setHeaderByName("X-Test", null, true);
        assertEquals(Map.of("X-Test", ""), headers(response));
        response.setHeaderMap(null);
        assertEquals(Map.of(), headers(response));
        response.dispose();
    }
}
