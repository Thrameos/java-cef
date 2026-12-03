// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefLoadHandler.ErrorCode;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.HashMap;
import java.util.Map;

// Exercise standalone responses and the read-only response passed to
// CefResourceRequestHandler.onResourceResponse().
@ExtendWith(TestSetupExtension.class)
class CefResponseTest {
    private static final String URL = "https://response.test/page.html";

    @Test
    void scalarValuesRoundTrip() {
        CefResponse response = CefResponse.create();
        try {
            assertFalse(response.isReadOnly());
            assertEquals(ErrorCode.ERR_NONE, response.getError());
            assertEquals(0, response.getStatus());
            assertEquals("", response.getStatusText());
            assertEquals("", response.getMimeType());
            assertEquals("", response.getCharset());
            Map<String, String> headers = new HashMap<>();
            response.getHeaderMap(headers);
            assertTrue(headers.isEmpty());

            response.setStatus(404);
            response.setStatusText("Not Found");
            response.setMimeType("text/plain");
            response.setCharset("utf-8");
            assertEquals(404, response.getStatus());
            assertEquals("Not Found", response.getStatusText());
            assertEquals("text/plain", response.getMimeType());
            assertEquals("utf-8", response.getCharset());
        } finally {
            response.dispose();
        }
    }

    @Test
    void everyErrorCodeRoundTrips() {
        CefResponse response = CefResponse.create();
        try {
            for (ErrorCode code : ErrorCode.values()) {
                // JCEF has no native mapping for this code, which CEF no longer
                // defines, so it reads back as ERR_NONE.
                if (code == ErrorCode.ERR_CERT_SYMANTEC_LEGACY) continue;
                response.setError(code);
                assertEquals(code, response.getError());
            }
        } finally {
            response.dispose();
        }
    }

    @Test
    void headerByNameHonorsOverwriteAndIgnoresCase() {
        CefResponse response = CefResponse.create();
        try {
            response.setHeaderByName("X-Test", "first", false);
            assertEquals("first", response.getHeaderByName("x-test"));

            response.setHeaderByName("x-TEST", "second", false);
            assertEquals("first", response.getHeaderByName("X-Test"));

            response.setHeaderByName("x-TEST", "third", true);
            assertEquals("third", response.getHeaderByName("X-Test"));

            Map<String, String> headers = new HashMap<>();
            response.getHeaderMap(headers);
            assertEquals(1, headers.size());
        } finally {
            response.dispose();
        }
    }

    @Test
    void setHeaderMapReplacesHeaders() {
        CefResponse response = CefResponse.create();
        try {
            response.setHeaderByName("X-Old", "old", true);

            Map<String, String> headers = new HashMap<>();
            headers.put("X-One", "1");
            headers.put("X-Two", "2");
            response.setHeaderMap(headers);

            Map<String, String> readBack = new HashMap<>();
            response.getHeaderMap(readBack);
            assertEquals(headers, readBack);
            assertEquals("", response.getHeaderByName("X-Old"));
        } finally {
            response.dispose();
        }
    }

    @Test
    void resourceResponseIsReadOnly() {
        HashMap<String, String> headers = new HashMap<>();
        headers.put("X-Test", "value");
        boolean[] gotResponse = {false};
        boolean[] readOnly = {false};
        int[] status = {0};
        String[] mimeType = {null};
        String[] header = {null};

        TestFrame frame = new TestFrame() {
            @Override
            protected void setupTest() {
                addResource(URL, "<html><body>response</body></html>", "text/html", headers);
                createBrowser(URL);
                super.setupTest();
            }

            @Override
            public boolean onResourceResponse(
                    CefBrowser browser, CefFrame frame, CefRequest request, CefResponse response) {
                if (URL.equals(request.getURL()) && !gotResponse[0]) {
                    gotResponse[0] = true;
                    readOnly[0] = response.isReadOnly();
                    status[0] = response.getStatus();
                    mimeType[0] = response.getMimeType();
                    header[0] = response.getHeaderByName("X-Test");
                }
                return false;
            }

            @Override
            public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                if (frame.isMain()) terminateTest();
            }

            @Override
            public void onLoadError(CefBrowser browser, CefFrame frame, ErrorCode errorCode,
                    String errorText, String failedUrl) {
                if (frame.isMain()) terminateTest();
            }
        };
        frame.awaitCompletion();

        assertTrue(gotResponse[0]);
        assertTrue(readOnly[0]);
        assertEquals(200, status[0]);
        assertEquals("text/html", mimeType[0]);
        assertEquals("value", header[0]);
    }
}
