// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefResourceRequestHandler;
import org.cef.misc.BoolRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.Map;

// CefResponse.getHeaderMap() must not lose the values of repeated headers.
@ExtendWith(TestSetupExtension.class)
class RepeatedResponseHeadersTest {
    // Loads a page that is served with |headers|, which are pairs of a name and
    // a value. Returns the header map that onResourceResponse() gets.
    private static Map<String, String> load(String... headers) throws Exception {
        Map<String, String> received = new HashMap<>();
        HttpServer server =
                HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            for (int i = 0; i < headers.length; i += 2)
                exchange.getResponseHeaders().add(headers[i], headers[i + 1]);
            exchange.getResponseHeaders().add("Content-Type", "text/html");
            byte[] body = "<html></html>".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/page";
        try {
            TestFrame frame = new TestFrame() {
                @Override
                protected void setupTest() {
                    createBrowser(url, true /* useOSR */);
                }

                @Override
                public CefResourceRequestHandler getResourceRequestHandler(CefBrowser browser,
                        CefFrame frame, CefRequest request, boolean isNavigation,
                        boolean isDownload, String requestInitiator,
                        BoolRef disableDefaultHandling) {
                    // Use the server above.
                    return this;
                }

                @Override
                public boolean onResourceResponse(CefBrowser browser, CefFrame frame,
                        CefRequest request, CefResponse response) {
                    if (url.equals(request.getURL())) response.getHeaderMap(received);
                    return false;
                }

                @Override
                public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                    terminateTest();
                }
            };
            frame.awaitCompletion();
        } finally {
            server.stop(0);
        }
        return received;
    }

    // Finds the header |name| in any case and checks that it has all |values|.
    private static void checkValues(Map<String, String> headers, String name, String... values) {
        String found = null;
        for (Map.Entry<String, String> entry : headers.entrySet())
            if (entry.getKey().equalsIgnoreCase(name)) found = entry.getValue();
        for (String value : values)
            assertTrue(found != null && found.contains(value),
                    value + " is missing in " + name + ": " + found);
    }

    // Control: no header is repeated.
    @Test
    void singleHeaders() throws Exception {
        Map<String, String> headers = load("X-Test", "one", "Set-Cookie", "first=1");
        checkValues(headers, "X-Test", "one");
        checkValues(headers, "Set-Cookie", "first=1");
    }

    @Test
    void repeatedHeader() throws Exception {
        checkValues(load("X-Test", "one", "X-Test", "two"), "X-Test", "one", "two");
    }

    @Test
    void repeatedSetCookie() throws Exception {
        checkValues(load("Set-Cookie", "first=1", "Set-Cookie", "second=2"), "Set-Cookie",
                "first=1", "second=2");
    }
}
