// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefCookieAccessFilter;
import org.cef.handler.CefLoadHandler.ErrorCode;
import org.cef.network.CefCookie;
import org.cef.network.CefCookieManager;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Exercise the global cookie manager against cookies set by a response.
//
// A page sets a cookie with a Set-Cookie header. Once it has loaded, the cookie
// is visited from the UI thread. A second page on the same host is then loaded
// and the cookies sent with it are recorded by a CefCookieAccessFilter.
//
// JCEF reports no completion for cookie changes. In practice, changes requested
// on the UI thread before the second load starts are applied before the cookies
// for its request are read.
@ExtendWith(TestSetupExtension.class)
class CefCookieManagerTest {
    private abstract static class CookieFrame extends TestFrame {
        final String host_;
        final String setUrl_;
        final String sendUrl_;
        final List<String> sent_ = Collections.synchronizedList(new ArrayList<>());

        CookieFrame(String host, String cookie) {
            super();
            host_ = host;
            setUrl_ = "https://" + host + "/set.html";
            sendUrl_ = "https://" + host + "/send.html";
            HashMap<String, String> headers = new HashMap<>();
            headers.put("Set-Cookie", cookie);
            addResource(setUrl_, "<html><body>set</body></html>", "text/html", headers);
            addResource(sendUrl_, "<html><body>send</body></html>", "text/html");
            createBrowser(setUrl_);
        }

        // Called on the UI thread once |setUrl_| has loaded. Must eventually
        // load |sendUrl_| or terminate the test.
        abstract void onCookieSet(CefBrowser browser);

        @Override
        public CefCookieAccessFilter getCookieAccessFilter(
                CefBrowser browser, CefFrame frame, CefRequest request) {
            return new CefCookieAccessFilter() {
                @Override
                public boolean canSendCookie(
                        CefBrowser browser, CefFrame frame, CefRequest request, CefCookie cookie) {
                    if (sendUrl_.equals(request.getURL())) sent_.add(cookie.name);
                    return true;
                }

                @Override
                public boolean canSaveCookie(CefBrowser browser, CefFrame frame, CefRequest request,
                        CefResponse response, CefCookie cookie) {
                    return true;
                }
            };
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (!frame.isMain()) return;
            if (setUrl_.equals(frame.getURL())) {
                onCookieSet(browser);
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
    void visitUrlCookiesReportsStoredCookie() throws InterruptedException {
        List<CefCookie> visited = Collections.synchronizedList(new ArrayList<>());
        int[] countAndTotal = {-1, -1};
        CountDownLatch done = new CountDownLatch(1);

        CookieFrame frame = new CookieFrame(
                "cookie-visit.test", "visited=yes; Path=/; HttpOnly; Max-Age=3600") {
            @Override
            void onCookieSet(CefBrowser browser) {
                CefCookieManager.getGlobalManager().visitUrlCookies(
                        setUrl_, true, (cookie, count, total, delete) -> {
                            visited.add(cookie);
                            countAndTotal[0] = count;
                            countAndTotal[1] = total;
                            done.countDown();
                            return true;
                        });
            }
        };
        // The visitor is not called if no cookies are found.
        boolean finished = done.await(30, TimeUnit.SECONDS);
        frame.terminateTest();
        frame.awaitCompletion();

        assertTrue(finished, "no cookies were visited");
        assertEquals(1, visited.size());
        CefCookie cookie = visited.get(0);
        assertEquals("visited", cookie.name);
        assertEquals("yes", cookie.value);
        assertEquals("cookie-visit.test", cookie.domain);
        assertEquals("/", cookie.path);
        assertTrue(cookie.httponly);
        assertTrue(cookie.hasExpires);
        assertTrue(cookie.expires.after(cookie.creation));
        assertEquals(0, countAndTotal[0]);
        assertEquals(1, countAndTotal[1]);
    }

    @Test
    void visitorDeleteAndSetCookieApplyToNextRequest() {
        CookieFrame frame = new CookieFrame("cookie-replace.test", "old=1; Path=/") {
            @Override
            void onCookieSet(CefBrowser browser) {
                CefCookieManager manager = CefCookieManager.getGlobalManager();
                manager.visitUrlCookies(setUrl_, true, (cookie, count, total, delete) -> {
                    delete.set(true);
                    Date now = new Date();
                    manager.setCookie(setUrl_,
                            new CefCookie(
                                    "new", "2", host_, "/", false, false, now, now, false, null));
                    browser.loadURL(sendUrl_);
                    return false;
                });
            }
        };
        frame.awaitCompletion();

        assertEquals(Collections.singletonList("new"), frame.sent_);
    }

    @Test
    void deleteCookiesRemovesOnlyNamedCookie() {
        // Deleting a different name leaves the cookie in place.
        assertEquals(Collections.singletonList("kept"),
                sentAfterDelete("cookie-keep.test", "kept=1; Path=/", "other"));
        assertEquals(Collections.emptyList(),
                sentAfterDelete("cookie-delete.test", "doomed=1; Path=/", "doomed"));
    }

    // Returns the cookies sent to |host| after |cookie| is set and the cookies
    // named |deleteName| are deleted.
    private static List<String> sentAfterDelete(String host, String cookie, String deleteName) {
        CookieFrame frame = new CookieFrame(host, cookie) {
            @Override
            void onCookieSet(CefBrowser browser) {
                CefCookieManager.getGlobalManager().deleteCookies(setUrl_, deleteName);
                browser.loadURL(sendUrl_);
            }
        };
        frame.awaitCompletion();
        return frame.sent_;
    }
}
