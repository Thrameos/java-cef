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

import org.cef.CefRequestContextSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefRequestContext;
import org.cef.handler.CefLoadHandler.ErrorCode;
import org.cef.handler.CefRequestContextHandler;
import org.cef.handler.CefResourceHandler;
import org.cef.handler.CefResourceRequestHandler;
import org.cef.handler.CefResourceRequestHandlerAdapter;
import org.cef.misc.BoolRef;
import org.cef.network.CefRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

// Exercise global and custom request contexts and CefRequestContextHandler.
@ExtendWith(TestSetupExtension.class)
class CefRequestContextTest {
    private static final String URL = "https://request-context.test/page.html";
    private static final String CONTENT = "<html><body>context</body></html>";

    // Serves |URL| for requests that the browser's client does not handle.
    private static class ServingContextHandler implements CefRequestContextHandler {
        volatile String requestUrl_;
        volatile boolean isNavigation_;
        volatile String acceptLanguage_;

        @Override
        public CefResourceRequestHandler getResourceRequestHandler(CefBrowser browser,
                CefFrame frame, CefRequest request, boolean isNavigation, boolean isDownload,
                String requestInitiator, BoolRef disableDefaultHandling) {
            disableDefaultHandling.set(true);
            if (!URL.equals(request.getURL())) return null;
            requestUrl_ = request.getURL();
            isNavigation_ = isNavigation;
            acceptLanguage_ = request.getHeaderByName("Accept-Language");
            return new CefResourceRequestHandlerAdapter() {
                @Override
                public CefResourceHandler getResourceHandler(
                        CefBrowser browser, CefFrame frame, CefRequest request) {
                    return new TestResourceHandler(CONTENT, "text/html", null);
                }
            };
        }
    }

    @Test
    void contextHandlerServesRequests() {
        CefRequestContext global = CefRequestContext.getGlobalContext();
        assertTrue(global.isGlobal());
        assertNull(global.getHandler());
        assertSame(global, CefRequestContext.getGlobalContext());

        CefRequestContextSettings settings = new CefRequestContextSettings();
        settings.accept_language_list = "fr-CH";
        ServingContextHandler handler = new ServingContextHandler();
        CefRequestContext context = CefRequestContext.createContext(settings, handler);
        assertFalse(context.isGlobal());
        assertSame(handler, context.getHandler());
        int[] status = {0};

        TestFrame frame = new TestFrame() {
            @Override
            protected void setupTest() {
                createBrowser(URL, false /* useOSR */, context);
                super.setupTest();
            }

            // Leave resource handling to the request context handler.
            @Override
            public CefResourceRequestHandler getResourceRequestHandler(CefBrowser browser,
                    CefFrame frame, CefRequest request, boolean isNavigation, boolean isDownload,
                    String requestInitiator, BoolRef disableDefaultHandling) {
                disableDefaultHandling.set(true);
                return null;
            }

            @Override
            public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                if (!frame.isMain()) return;
                status[0] = httpStatusCode;
                terminateTest();
            }

            @Override
            public void onLoadError(CefBrowser browser, CefFrame frame, ErrorCode errorCode,
                    String errorText, String failedUrl) {
                if (frame.isMain()) terminateTest();
            }
        };
        // The browser disposes its request context when it closes. Disposing it
        // here as well could race with that.
        frame.awaitCompletion();

        assertEquals(URL, handler.requestUrl_);
        assertTrue(handler.isNavigation_);
        assertNotNull(handler.acceptLanguage_);
        assertTrue(handler.acceptLanguage_.startsWith("fr-CH"), handler.acceptLanguage_);
        assertEquals(200, status[0]);
    }
}
