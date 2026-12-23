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
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;

// G153: CefClient's KeyboardFocusManager property listener reads the volatile
// field focusedBrowser_ several times without snapshotting it:
//
//   if (focusedBrowser_ != null) {
//       Component browserUI = focusedBrowser_.getUIComponent();   // read again
//       ...
//       focusedBrowser_.setFocus(false);                          // read again
//       focusedBrowser_ = null;
//   }
//
// Another thread (onGotFocus/onTakeFocus) may set focusedBrowser_ = null between
// the null check and a later read, so a read dereferences null -> NPE thrown
// inside AWT's property-change dispatch.
//
// This test drives the exact interleaving deterministically: the browser's
// getUIComponent() clears focusedBrowser_ (standing in for the concurrent
// onTakeFocus) so that the subsequent focusedBrowser_.setFocus() read sees null.
// A fix that snapshots focusedBrowser_ into a local makes this pass.
@ExtendWith(TestSetupExtension.class)
class FocusPropertyChangeRaceTest {
    @Test
    void propertyChangeSurvivesConcurrentClear() throws Exception {
        CefClient client = CefApp.getInstance().createClient();
        try {
            Field fcb = CefClient.class.getDeclaredField("focusedBrowser_");
            fcb.setAccessible(true);
            Field fpcl = CefClient.class.getDeclaredField("propertyChangeListener");
            fpcl.setAccessible(true);
            PropertyChangeListener pcl = (PropertyChangeListener) fpcl.get(client);

            final Canvas canvas = new Canvas();

            CefBrowser browser = (CefBrowser) Proxy.newProxyInstance(
                    CefBrowser.class.getClassLoader(), new Class<?>[] {CefBrowser.class},
                    (proxy, method, args) -> {
                        if (method.getName().equals("getUIComponent")) {
                            // Model a concurrent onTakeFocus()/onGotFocus() clearing the
                            // field between the null check and the later re-read.
                            fcb.set(client, null);
                            return canvas;
                        }
                        return null;
                    });

            fcb.set(client, browser);

            // oldValue == canvas so isPartOf() is true; newValue non-null so the
            // Linux "focus deactivated" early-return is not taken.
            PropertyChangeEvent evt =
                    new PropertyChangeEvent(client, "focusOwner", canvas, new Object());

            // BUG: NullPointerException from focusedBrowser_.setFocus(false).
            assertDoesNotThrow(() -> pcl.propertyChange(evt));
        } finally {
            fpclReset(client);
            client.dispose();
        }
    }

    // Make sure a half-set focusedBrowser_ does not confuse dispose().
    private static void fpclReset(CefClient client) {
        try {
            Field fcb = CefClient.class.getDeclaredField("focusedBrowser_");
            fcb.setAccessible(true);
            fcb.set(client, null);
        } catch (Exception ignored) {
        }
    }
}
