// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Canvas;
import java.awt.Component;
import java.awt.Container;
import java.awt.FocusTraversalPolicy;
import java.lang.reflect.Proxy;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

// G165: CefClient.onTakeFocus() walks up to a FocusTraversalPolicy and, when the
// policy returns no component after/before the browser, calls
//   policy.getDefaultComponent(parent).requestFocus()
// with no null check. getDefaultComponent() is allowed to return null (e.g. a
// window whose only focusable child is the browser being left), which makes the
// line throw NullPointerException instead of simply doing nothing. The focus is
// then never cleared and the application's focus handler is never called.
@ExtendWith(TestSetupExtension.class)
class TakeFocusNoDefaultComponentTest {
    private static final class NullPolicy extends FocusTraversalPolicy {
        @Override
        public Component getComponentAfter(Container c, Component a) {
            return null;
        }
        @Override
        public Component getComponentBefore(Container c, Component a) {
            return null;
        }
        @Override
        public Component getFirstComponent(Container c) {
            return null;
        }
        @Override
        public Component getLastComponent(Container c) {
            return null;
        }
        @Override
        public Component getDefaultComponent(Container c) {
            return null;
        }
    }

    @Test
    void takeFocusWhenNoComponentCanReceiveIt() throws Exception {
        CefClient client = CefApp.getInstance().createClient();
        try {
            final Canvas canvas = new Canvas();
            final JPanel panel = new JPanel();
            SwingUtilities.invokeAndWait(() -> {
                panel.setFocusTraversalPolicyProvider(true);
                panel.setFocusTraversalPolicy(new NullPolicy());
                panel.add(canvas);
            });

            CefBrowser browser = (CefBrowser) Proxy.newProxyInstance(
                    CefBrowser.class.getClassLoader(), new Class<?>[] {CefBrowser.class},
                    (proxy, method, args) -> {
                        if (method.getName().equals("getUIComponent")) return canvas;
                        return null;
                    });

            // BUG: throws NullPointerException at getDefaultComponent(parent).requestFocus().
            assertDoesNotThrow(() -> client.onTakeFocus(browser, true));
        } finally {
            client.dispose();
        }
    }
}
