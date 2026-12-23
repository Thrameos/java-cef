// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefRequestContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

// setPreference() must store the data of any ByteBuffer, or report an error.
@ExtendWith(TestSetupExtension.class)
class PreferenceByteBufferTest {
    private static final String TEST_URL = "https://preference-buffer.test/test.html";
    private static final byte[] DATA = {1, 2, 3, 4};

    // Stores |value| as an entry of a dictionary preference. Returns the error
    // from setPreference(), or null, and puts the stored entries in |stored|.
    @SuppressWarnings("unchecked")
    private static String store(Object value, Map<String, Object> stored) {
        String[] result = {null};
        String[] error = {null};
        TestFrame frame = new TestFrame() {
            @Override
            protected void setupTest() {
                addResource(TEST_URL, "<html></html>", "text/html");
                createBrowser(TEST_URL, true /* useOSR */);
            }

            // Preferences can only be used on the CEF UI thread.
            @Override
            public void onAfterCreated(CefBrowser browser) {
                super.onAfterCreated(browser);
                CefRequestContext context = CefRequestContext.getGlobalContext();
                try {
                    // The specific preference doesn't matter.
                    String name = findDictionary(context, context.getAllPreferences(true), "");
                    result[0] = name;
                    if (name == null) return;
                    Object original = context.getPreference(name);
                    Map<String, Object> map = new HashMap<>();
                    map.put("known", "kept");
                    map.put("tested", value);
                    try {
                        error[0] = context.setPreference(name, map);
                        stored.putAll((Map<String, Object>) context.getPreference(name));
                    } finally {
                        context.setPreference(name, original);
                    }
                } finally {
                    terminateTest();
                }
            }
        };
        frame.awaitCompletion();
        assertNotNull(result[0], "no settable dictionary preference found");
        if (error[0] == null) assertEquals("kept", stored.get("known"));
        return error[0];
    }

    @SuppressWarnings("unchecked")
    private static String findDictionary(
            CefRequestContext context, Map<String, Object> map, String prefix) {
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!(entry.getValue() instanceof Map)) continue;
            String name = prefix + entry.getKey();
            if (context.getPreference(name) instanceof Map && context.canSetPreference(name))
                return name;
            name = findDictionary(context, (Map<String, Object>) entry.getValue(), name + ".");
            if (name != null) return name;
        }
        return null;
    }

    private static void checkBuffer(ByteBuffer buffer) {
        Map<String, Object> stored = new HashMap<>();
        // An error is fine, but lost data is not.
        if (store(buffer, stored) != null) return;
        Object result = stored.get("tested");
        assertTrue(result instanceof ByteBuffer,
                "setPreference() reported success, but stored " + stored);
        assertEquals(ByteBuffer.wrap(DATA), result);
    }

    // Control: a direct buffer.
    @Test
    void directBufferIsStored() {
        ByteBuffer buffer = ByteBuffer.allocateDirect(DATA.length);
        buffer.put(DATA).flip();
        checkBuffer(buffer);
    }

    @Test
    void wrappedArrayIsStoredOrRejected() {
        checkBuffer(ByteBuffer.wrap(DATA));
    }
}
