// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefCookieAccessFilter;
import org.cef.handler.CefLoadHandler.ErrorCode;
import org.cef.network.CefCookie;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

// Exercise CefCookieAccessFilter for cookies set by a response and sent with a
// later request to the same host. Each test uses its own host so that cookies
// stored by one test are not sent by another.
@ExtendWith(TestSetupExtension.class)
class CefCookieAccessFilterTest {
    private static class CookieFrame extends TestFrame {
        private final String setUrl_;
        private final String sendUrl_;
        private final boolean allowSave_;
        final List<CefCookie> saved_ = Collections.synchronizedList(new ArrayList<>());
        final List<CefCookie> sent_ = Collections.synchronizedList(new ArrayList<>());
        volatile String saveUrl_;
        volatile String saveResponseHeader_;

        // Loads |setUrl|, which sets |cookie|, then |sendUrl| on the same host.
        CookieFrame(String host, String cookie, boolean allowSave) {
            super();
            setUrl_ = "https://" + host + "/set.html";
            sendUrl_ = "https://" + host + "/send.html";
            allowSave_ = allowSave;
            HashMap<String, String> headers = new HashMap<>();
            headers.put("Set-Cookie", cookie);
            addResource(setUrl_, "<html><body>set</body></html>", "text/html", headers);
            addResource(sendUrl_, "<html><body>send</body></html>", "text/html");
            createBrowser(setUrl_);
        }

        @Override
        public CefCookieAccessFilter getCookieAccessFilter(
                CefBrowser browser, CefFrame frame, CefRequest request) {
            return new CefCookieAccessFilter() {
                @Override
                public boolean canSendCookie(
                        CefBrowser browser, CefFrame frame, CefRequest request, CefCookie cookie) {
                    if (sendUrl_.equals(request.getURL())) sent_.add(cookie);
                    return true;
                }

                @Override
                public boolean canSaveCookie(CefBrowser browser, CefFrame frame, CefRequest request,
                        CefResponse response, CefCookie cookie) {
                    saveUrl_ = request.getURL();
                    saveResponseHeader_ = response.getHeaderByName("Set-Cookie");
                    saved_.add(cookie);
                    return allowSave_;
                }
            };
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (!frame.isMain()) return;
            if (setUrl_.equals(frame.getURL())) {
                browser.loadURL(sendUrl_);
            } else {
                terminateTest();
            }
        }

        @Override
        public void onLoadError(CefBrowser browser, CefFrame frame, ErrorCode errorCode,
                String errorText, String failedUrl) {
            if (frame.isMain()) terminateTest();
        }
    }

    @Test
    void savedCookieIsSentWithNextRequest() {
        long before = System.currentTimeMillis();
        CookieFrame frame =
                new CookieFrame("cookie-save.test", "saved=yes; Path=/; Max-Age=3600", true);
        frame.awaitCompletion();

        assertEquals(1, frame.saved_.size());
        CefCookie saved = frame.saved_.get(0);
        assertEquals("saved", saved.name);
        assertEquals("yes", saved.value);
        assertEquals("cookie-save.test", saved.domain);
        assertEquals("/", saved.path);
        assertFalse(saved.httponly);
        assertTrue(saved.hasExpires);
        assertNotNull(saved.expires);
        // Max-Age is relative to the time the response was received.
        long lifetime = saved.expires.getTime() - before;
        assertTrue(lifetime > 3500 * 1000L && lifetime <= 3700 * 1000L, "lifetime " + lifetime);
        assertEquals("https://cookie-save.test/set.html", frame.saveUrl_);
        assertEquals("saved=yes; Path=/; Max-Age=3600", frame.saveResponseHeader_);

        assertEquals(1, frame.sent_.size());
        CefCookie sent = frame.sent_.get(0);
        assertEquals("saved", sent.name);
        assertEquals("yes", sent.value);
    }

    @Test
    void sessionAndHttpOnlyAttributesAreReported() {
        CookieFrame frame =
                new CookieFrame("cookie-attrs.test", "session=1; Path=/; Secure; HttpOnly", true);
        frame.awaitCompletion();

        assertEquals(1, frame.saved_.size());
        CefCookie saved = frame.saved_.get(0);
        assertEquals("session", saved.name);
        assertTrue(saved.secure);
        assertTrue(saved.httponly);
        assertFalse(saved.hasExpires);
        assertEquals(1, frame.sent_.size());
        assertEquals("session", frame.sent_.get(0).name);
    }

    @Test
    void rejectedCookieIsNotSent() {
        CookieFrame frame = new CookieFrame("cookie-reject.test", "rejected=yes; Path=/", false);
        frame.awaitCompletion();

        assertEquals(1, frame.saved_.size());
        assertEquals("rejected", frame.saved_.get(0).name);
        assertTrue(frame.sent_.isEmpty(), "rejected cookie was sent");
    }
}
