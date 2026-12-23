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

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

// setPreference() must store every value of a map or list, or report an error.
@ExtendWith(TestSetupExtension.class)
class PreferenceValueTypesTest {
    private static final String TEST_URL = "https://preference-types.test/test.html";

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

    private static void checkNumber(Number value) {
        Map<String, Object> stored = new HashMap<>();
        // An error is fine, but a lost value is not.
        if (store(value, stored) != null) return;
        Object result = stored.get("tested");
        assertTrue(result instanceof Number,
                "setPreference() reported success, but " + value.getClass().getSimpleName()
                        + " was stored as " + result + " in " + stored);
        assertEquals(value.doubleValue(), ((Number) result).doubleValue());
    }

    // Controls: supported types.
    @Test
    void integerIsStored() {
        checkNumber(2);
    }

    @Test
    void doubleIsStored() {
        checkNumber(2.5);
    }

    @Test
    void longIsStoredOrRejected() {
        checkNumber(2L);
    }

    @Test
    void floatIsStoredOrRejected() {
        checkNumber(2.5f);
    }

    @Test
    void nullInListIsStoredOrRejected() {
        Map<String, Object> stored = new HashMap<>();
        if (store(Arrays.asList(1, null), stored) != null) return;
        assertEquals(Arrays.asList(1, null), stored.get("tested"));
    }
}
