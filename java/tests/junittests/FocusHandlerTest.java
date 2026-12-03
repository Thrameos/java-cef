// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE.txt file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.handler.CefFocusHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Canvas;
import java.awt.Component;
import java.awt.Container;
import java.awt.DefaultKeyboardFocusManager;
import java.awt.KeyboardFocusManager;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

@ExtendWith(TestSetupExtension.class)
class FocusHandlerTest {
    @Test
    void gotFocusDoesNotRequestFocusAgain() {
        CefClient client = CefApp.getInstance().createClient();
        AtomicInteger focusRequests = new AtomicInteger();
        AtomicInteger notifications = new AtomicInteger();
        CefBrowser browser = (CefBrowser) Proxy.newProxyInstance(CefBrowser.class.getClassLoader(),
                new Class<?>[] {CefBrowser.class}, (proxy, method, args) -> {
                    if (method.getName().equals("setFocus") && (Boolean) args[0]) {
                        // Model native focus delivery that synchronously reenters the client.
                        // Bound reentry so a regression fails instead of overflowing the stack.
                        if (focusRequests.incrementAndGet() == 1) {
                            client.onGotFocus((CefBrowser) proxy);
                        }
                    }
                    return null;
                });
        client.addFocusHandler(new CefFocusHandlerAdapter() {
            @Override
            public void onGotFocus(CefBrowser focusedBrowser) {
                assertSame(browser, focusedBrowser);
                notifications.incrementAndGet();
            }
        });

        try {
            client.onGotFocus(browser);
            assertEquals(0, focusRequests.get());
            assertEquals(1, notifications.get());
        } finally {
            client.dispose();
        }
    }

    // Exposes focus property changes to the test.
    private static final class TestFocusManager extends DefaultKeyboardFocusManager {
        void fireFocusOwnerChange(Object oldValue, Object newValue) {
            firePropertyChange("focusOwner", oldValue, newValue);
        }
    }

    @Test
    void focusLeavingContainerReleasesBrowserFocus() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            KeyboardFocusManager previous = KeyboardFocusManager.getCurrentKeyboardFocusManager();
            TestFocusManager manager = new TestFocusManager();
            KeyboardFocusManager.setCurrentKeyboardFocusManager(manager);
            CefClient client = CefApp.getInstance().createClient();
            try {
                Component browserUI = new Canvas();
                List<Boolean> focus = new ArrayList<>();
                CefBrowser browser =
                        (CefBrowser) Proxy.newProxyInstance(CefBrowser.class.getClassLoader(),
                                new Class<?>[] {CefBrowser.class}, (proxy, method, args) -> {
                                    if (method.getName().equals("getUIComponent")) return browserUI;
                                    if (method.getName().equals("setFocus"))
                                        focus.add((Boolean) args[0]);
                                    return null;
                                });
                // The browser is not the container's first child.
                Container container = new Container();
                container.add(new Canvas());
                container.add(browserUI);

                client.onGotFocus(browser);
                manager.fireFocusOwnerChange(container, new Canvas());
                assertEquals(Arrays.asList(false), focus);
            } finally {
                client.dispose();
                KeyboardFocusManager.setCurrentKeyboardFocusManager(previous);
            }
        });
    }
}
