// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefRequestContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

// Exercise preference access on the global request context. Preferences must be
// accessed on the browser process UI thread, so each check runs from
// CefLifeSpanHandler.onAfterCreated().
@ExtendWith(TestSetupExtension.class)
class CefRequestContextPreferencesTest {
    private static final String TEST_URL = "https://preferences.test/page.html";
    private static final String CONTENT = "<html><body>preferences</body></html>";
    private static final String UNKNOWN = "jcef.test.no_such_preference";
    // Harmless settable preferences of each scalar type.
    private static final String BOOLEAN_PREF = "enable_do_not_track";
    private static final String INTEGER_PREF = "webkit.webprefs.default_font_size";
    private static final String STRING_PREF = "intl.accept_languages";

    private static void onUiThread(Consumer<CefRequestContext> check) {
        Throwable[] failure = {null};
        TestFrame frame = new TestFrame() {
            @Override
            protected void setupTest() {
                addResource(TEST_URL, CONTENT, "text/html");
                createBrowser(TEST_URL, true /* useOSR */);
                super.setupTest();
            }

            @Override
            public void onAfterCreated(CefBrowser browser) {
                super.onAfterCreated(browser);
                try {
                    check.accept(CefRequestContext.getGlobalContext());
                } catch (Throwable t) {
                    failure[0] = t;
                } finally {
                    terminateTest();
                }
            }
        };
        frame.awaitCompletion();
        if (failure[0] instanceof Error) throw(Error) failure[0];
        if (failure[0] != null) throw new AssertionError(failure[0]);
    }

    // getAllPreferences() nests preferences by dotted-name segment. Returns
    // every node of the tree by its full dotted name.
    @SuppressWarnings("unchecked")
    private static Map<String, Object> flatten(Map<String, Object> map) {
        Map<String, Object> out = new TreeMap<>();
        flatten(map, "", out);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void flatten(Map<String, Object> map, String prefix, Map<String, Object> out) {
        for (Map.Entry<String, Object> e : map.entrySet()) {
            String name = prefix + e.getKey();
            out.put(name, e.getValue());
            if (e.getValue() instanceof Map) {
                flatten((Map<String, Object>) e.getValue(), name + ".", out);
            }
        }
    }

    @Test
    void allPreferencesMatchIndividualLookups() {
        onUiThread(context -> {
            Map<String, Object> all = flatten(context.getAllPreferences(true));
            int registered = 0;
            for (Map.Entry<String, Object> e : all.entrySet()) {
                if (!context.hasPreference(e.getKey())) continue;
                registered++;
                assertEquals(e.getValue(), context.getPreference(e.getKey()), e.getKey());
            }
            assertTrue(registered > 0, "no registered preferences in " + all.keySet());

            // Values that differ from their defaults are also reported when
            // defaults are included. Without defaults, a dictionary contains
            // only its changed entries, so only the other values are compared.
            Map<String, Object> changed = flatten(context.getAllPreferences(false));
            for (Map.Entry<String, Object> e : changed.entrySet()) {
                if (e.getValue() instanceof Map) continue;
                assertEquals(e.getValue(), all.get(e.getKey()), e.getKey());
            }
        });
    }

    @Test
    void unknownPreferenceIsNotFound() {
        onUiThread(context -> {
            assertFalse(context.hasPreference(UNKNOWN));
            assertNull(context.getPreference(UNKNOWN));
            assertFalse(context.canSetPreference(UNKNOWN));
            assertNotNull(context.setPreference(UNKNOWN, Boolean.TRUE));
        });
    }

    @Test
    void scalarPreferencesRoundTrip() {
        onUiThread(context -> {
            roundTrip(context, BOOLEAN_PREF, !(Boolean) context.getPreference(BOOLEAN_PREF));
            roundTrip(context, INTEGER_PREF, (Integer) context.getPreference(INTEGER_PREF) + 1);
            roundTrip(context, STRING_PREF, "fr-CH,fr");
        });
    }

    private static void roundTrip(CefRequestContext context, String name, Object value) {
        assertTrue(context.canSetPreference(name), name);
        Object original = context.getPreference(name);
        assertNotNull(original, name);
        String setError = context.setPreference(name, value);
        Object changed = context.getPreference(name);
        String restoreError = context.setPreference(name, original);
        assertNull(setError, name);
        assertEquals(value, changed, name);
        assertNull(restoreError, name);
        assertEquals(original, context.getPreference(name), name);
    }

    @Test
    void valueOfWrongTypeIsRejected() {
        onUiThread(context -> {
            Object original = context.getPreference(BOOLEAN_PREF);
            assertNotNull(original);
            assertNotNull(context.setPreference(BOOLEAN_PREF, "not a boolean"));
            assertNotNull(context.setPreference(BOOLEAN_PREF, Integer.valueOf(1)));
            assertEquals(original, context.getPreference(BOOLEAN_PREF));
        });
    }
}
