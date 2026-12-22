// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.network.CefCookie;
import org.cef.network.CefCookieManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Date;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

// Times must survive the trip to the cookie store and back.
@ExtendWith(TestSetupExtension.class)
class CookieTimeTest {
    private static Date storeAndRead(String name, Date expires) throws InterruptedException {
        String url = "https://cookie-time.test/";
        CefCookieManager manager = CefCookieManager.getGlobalManager();
        Date now = new Date();
        assertTrue(manager.setCookie(
                url, new CefCookie(name, "1", "", "/", false, false, now, now, true, expires)));

        // Cookies are stored asynchronously, so visit until this one is there.
        BlockingQueue<CefCookie> found = new LinkedBlockingQueue<>();
        CefCookie cookie = null;
        for (int i = 0; i < 100 && cookie == null; ++i) {
            assertTrue(manager.visitUrlCookies(url, true, (visited, count, total, delete) -> {
                if (visited.name.equals(name)) found.add(visited);
                return true;
            }));
            cookie = found.poll(100, TimeUnit.MILLISECONDS);
        }
        assertNotNull(cookie, "The cookie was not stored");
        return cookie.expires;
    }

    // One day from now, at a full second.
    private static long tomorrow() {
        return (System.currentTimeMillis() / 1000 + 24 * 60 * 60) * 1000;
    }

    @Test
    void fullSecondIsKept() throws InterruptedException {
        long time = tomorrow();
        assertEquals(time, storeAndRead("full", new Date(time)).getTime());
    }

    @Test
    void millisecondsAreKept() throws InterruptedException {
        long time = tomorrow() + 789;
        assertEquals(time, storeAndRead("millis", new Date(time)).getTime());
    }
}
