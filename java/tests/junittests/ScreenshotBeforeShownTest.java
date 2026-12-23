// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.image.BufferedImage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// G150: CefBrowserOsr.createScreenshot() reads canvas_.getGL().getGL2() with no
// check. For an off-screen browser whose GLCanvas was never realized (never
// added to a visible window) the canvas has no GLContext, so getGL() returns
// null and createScreenshot() throws NullPointerException synchronously (or, in
// the read-pixels path, returns a future that never completes). A fixed version
// should fail cleanly (an exceptionally-completed future / documented
// exception), never NPE and never hang.
@ExtendWith(TestSetupExtension.class)
class ScreenshotBeforeShownTest {
    @Test
    void screenshotOfNeverShownBrowser() throws Exception {
        CefClient client = CefApp.getInstance().createClient();
        CefBrowser browser = client.createBrowser("about:blank", true /* OSR */, false, null);
        try {
            // BUG: this call throws NullPointerException now (canvas never realized).
            CompletableFuture<BufferedImage> future = browser.createScreenshot(false);
            assertNotNull(future, "createScreenshot returned null");

            try {
                future.get(10, TimeUnit.SECONDS);
            } catch (ExecutionException clean) {
                // Acceptable: a clean, documented failure rather than NPE/hang.
            } catch (TimeoutException hung) {
                fail("createScreenshot future never completed for a never-shown browser");
            }
        } finally {
            client.dispose();
        }
    }
}
