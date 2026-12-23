// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

// This test lives in org.cef.browser because it needs the package-private
// CefBrowserOsr constructor to build an off-screen browser whose view rect
// is produced by the default CefRenderHandlerAdapter.getViewRect().
package org.cef.browser;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.cef.handler.CefRenderHandlerAdapter;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.BorderLayout;
import java.awt.Rectangle;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import tests.junittests.TestSetupExtension;

// CefRenderHandlerAdapter.getViewRect() returns an empty rectangle
// (0,0,0,0). CEF requires a non-empty view rect for an off-screen browser and
// enforces it with a CHECK (CHECK_GT(rc.width, 0) in render_widget_host_view
// _osr.cc), which fires in Release builds too. An off-screen browser that
// relies on the adapter default therefore aborts the whole process when CEF
// first asks for the view rect, before the browser is even created.
@ExtendWith(TestSetupExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class RenderHandlerAdapterViewRectTest {
    // A render handler that extends CefRenderHandlerAdapter without overriding
    // getViewRect(); it only supplies no-op bodies for the listener methods the
    // adapter leaves abstract, so getViewRect() is the adapter's own default.
    private static class BareRenderHandler extends CefRenderHandlerAdapter {
        @Override
        public void addOnPaintListener(Consumer<CefPaintEvent> listener) {}
        @Override
        public void setOnPaintListener(Consumer<CefPaintEvent> listener) {}
        @Override
        public void removeOnPaintListener(Consumer<CefPaintEvent> listener) {}
        @Override
        public void addOnAcceleratedPaintListener(Consumer<CefAcceleratedPaintEvent> listener) {}
        @Override
        public void setOnAcceleratedPaintListener(Consumer<CefAcceleratedPaintEvent> listener) {}
        @Override
        public void removeOnAcceleratedPaintListener(Consumer<CefAcceleratedPaintEvent> listener) {}
    }

    // An off-screen browser whose view rect comes straight from the default
    // CefRenderHandlerAdapter implementation.
    private static class AdapterRectBrowser extends CefBrowserOsr {
        private final boolean useAdapterDefault_;

        AdapterRectBrowser(CefClient client, String url, boolean useAdapterDefault) {
            super(client, url, false /* transparent */, null /* context */, null /* settings */);
            useAdapterDefault_ = useAdapterDefault;
        }

        @Override
        public Rectangle getViewRect(CefBrowser browser) {
            if (useAdapterDefault_) {
                // Exactly what a CefRenderHandlerAdapter subclass that does not
                // override getViewRect() hands back to CEF.
                return new BareRenderHandler().getViewRect(browser);
            }
            return new Rectangle(0, 0, 800, 600);
        }
    }

    private boolean runBrowser(boolean useAdapterDefault) throws InterruptedException {
        CefClient client = CefApp.getInstance().createClient();
        CountDownLatch created = new CountDownLatch(1);
        client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
            @Override
            public void onAfterCreated(CefBrowser browser) {
                created.countDown();
            }
        });

        AdapterRectBrowser browser =
                new AdapterRectBrowser(client, "about:blank", useAdapterDefault);
        JFrame frame = new JFrame();
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame.getContentPane().add(browser.getUIComponent(), BorderLayout.CENTER);
                frame.setSize(800, 600);
                frame.setVisible(true);
            });
            // A valid view rect lets the browser finish creating; an empty one
            // aborts the process before onAfterCreated ever fires.
            boolean ok = created.await(30, TimeUnit.SECONDS);
            SwingUtilities.invokeLater(() -> {
                browser.setCloseAllowed();
                browser.close(true);
                frame.dispose();
            });
            return ok;
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new RuntimeException(e);
        }
    }

    // Control: a proper non-empty view rect lets the browser create normally.
    @Test
    @Order(1)
    void properViewRectCreatesBrowser() throws InterruptedException {
        assertTrue(runBrowser(false /* useAdapterDefault */),
                "browser with an 800x600 view rect was not created in time");
    }

    // The adapter default (empty rect) must not abort the process; a fixed
    // adapter returns a non-empty rect and the browser creates normally.
    @Test
    @Order(2)
    void adapterDefaultViewRectCreatesBrowser() throws InterruptedException {
        assertTrue(runBrowser(true /* useAdapterDefault */),
                "browser with the default adapter view rect was not created in time");
    }
}
