// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefMessageRouter;
import org.cef.handler.CefMessageRouterHandler;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.concurrent.TimeUnit;

// Disposing a router must release its handlers.
@ExtendWith(TestSetupExtension.class)
class MessageRouterHandlerLeakTest {
    private final ReferenceQueue<CefMessageRouterHandler> collected_ = new ReferenceQueue<>();

    @Test
    void disposeReleasesHandler() throws Exception {
        assertCollected(createAndDispose(false));
    }

    @Test
    void removeHandlerAndDisposeReleaseHandler() throws Exception {
        assertCollected(createAndDispose(true));
    }

    // The only strong reference to the handler ends with this method.
    private WeakReference<CefMessageRouterHandler> createAndDispose(boolean remove) {
        CefMessageRouterHandler handler = new EmptyHandler();
        CefMessageRouter router = CefMessageRouter.create();
        assertTrue(router.addHandler(handler, true));
        if (remove) assertTrue(router.removeHandler(handler));
        router.dispose();
        return new WeakReference<>(handler, collected_);
    }

    private void assertCollected(WeakReference<CefMessageRouterHandler> reference)
            throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        Object cleared = null;
        while (cleared == null && System.nanoTime() < deadline) {
            System.gc();
            cleared = collected_.remove(100);
        }
        assertEquals(reference, cleared, "The handler is still referenced");
    }

    private static final class EmptyHandler extends CefMessageRouterHandlerAdapter {}
}
