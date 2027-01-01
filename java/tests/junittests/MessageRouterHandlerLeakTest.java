// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefMessageRouter;
import org.cef.handler.CefMessageRouterHandler;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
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

    @Test
    void disposeReleasesSharedHandlerWithLastRouter() throws Exception {
        CefMessageRouter first = CefMessageRouter.create();
        CefMessageRouter second = CefMessageRouter.create();
        CefMessageRouterHandler handler = new EmptyHandler();
        assertTrue(first.addHandler(handler, true));
        assertTrue(second.addHandler(handler, true));
        first.dispose();
        assertTrue(second.removeHandler(handler), "The second router lost the handler");
        second.dispose();
        WeakReference<CefMessageRouterHandler> reference = new WeakReference<>(handler, collected_);
        handler = null;
        assertCollected(reference);
    }

    @Test
    void removeHandlerReleasesHandlerOfLiveRouter() throws Exception {
        CefMessageRouter router = CefMessageRouter.create();
        try {
            assertCollected(addAndRemove(router));
        } finally {
            router.dispose();
        }
    }

    private WeakReference<CefMessageRouterHandler> addAndRemove(CefMessageRouter router) {
        CefMessageRouterHandler handler = new EmptyHandler();
        assertTrue(router.addHandler(handler, true));
        assertTrue(router.removeHandler(handler));
        return new WeakReference<>(handler, collected_);
    }

    @Test
    void disposeReleasesEqualHandlers() throws Exception {
        CefMessageRouter router = CefMessageRouter.create();
        CefMessageRouterHandler first = new EqualHandler();
        CefMessageRouterHandler second = new EqualHandler();
        assertTrue(router.addHandler(first, true));
        assertTrue(router.addHandler(second, true));
        router.dispose();
        // The native object of a handler goes with its last registration.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (isRegistered(first) || isRegistered(second)) {
            assertTrue(System.nanoTime() < deadline, "A handler is still registered");
            Thread.sleep(10);
        }
    }

    private static boolean isRegistered(CefMessageRouterHandler handler) {
        return handler.getNativeRef("CefMessageRouterHandler") != 0;
    }

    // An application may call the router while it holds the monitor of a handler.
    @Test
    void disposeDoesNotBlockOtherCalls() throws Exception {
        CefMessageRouter router = CefMessageRouter.create();
        CefMessageRouterHandler handler = new EmptyHandler();
        assertTrue(router.addHandler(handler, true));
        Thread disposer = new Thread(router::dispose);
        CountDownLatch done = new CountDownLatch(1);
        Thread caller = new Thread(() -> {
            synchronized (handler) {
                disposer.start();
                // Wait until dispose() waits for the monitor or is done.
                while (disposer.isAlive() && disposer.getState() != Thread.State.BLOCKED)
                    Thread.yield();
                router.removeHandler(handler);
            }
            done.countDown();
        });
        disposer.setDaemon(true);
        caller.setDaemon(true);
        caller.start();
        assertTrue(done.await(60, TimeUnit.SECONDS), "Deadlock with dispose()");
        disposer.join(TimeUnit.SECONDS.toMillis(60));
        assertFalse(disposer.isAlive(), "dispose() did not return");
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
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        Object cleared = null;
        while (cleared == null && System.nanoTime() < deadline) {
            System.gc();
            cleared = collected_.remove(100);
        }
        assertEquals(reference, cleared, "The handler is still referenced");
    }

    private static final class EmptyHandler extends CefMessageRouterHandlerAdapter {}

    // A router must tell its handlers apart even if they are equal.
    private static final class EqualHandler extends CefMessageRouterHandlerAdapter {
        @Override
        public boolean equals(Object other) {
            return other instanceof EqualHandler;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }
}
