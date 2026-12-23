// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefRequestContextSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefRequestContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

// CefRequestContext.setPreference() promises to return null on success or,
// on failure, "a detailed description of the problem". When a request context
// is created with a fresh cache path and a preference is set on it in the same
// UI task, its browser context is not finished initializing yet, so CEF's
// SetPreference() returns false without filling in the error string. The
// binding then hands back an empty (but non-null) string: callers see a
// failure with no description, and no way to know the context is still coming
// up.
@ExtendWith(TestSetupExtension.class)
class RequestContextPendingPreferenceTest {
    private static final String TEST_URL = "https://jcef.test/pending_preference.html";
    private static final String CONTENT = "<html><body>Pending preference</body></html>";
    private static final String SENTINEL_KEY = "jcef_pending_preference_test";

    private String prefName_;
    private String controlError_ = "not run"; // global context, already initialized
    private String pendingError_ = "not run"; // freshly created context
    private boolean createdContext_ = false;

    @Test
    @SuppressWarnings("unchecked")
    void setPreferenceOnPendingContext() {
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
                CefRequestContext newContext = null;
                try {
                    CefRequestContext global = CefRequestContext.getGlobalContext();

                    // Find any settable dictionary-typed preference; the
                    // specific preference does not matter.
                    Object original = null;
                    for (String name : flatten(global.getAllPreferences(true), "").keySet()) {
                        Object value = global.getPreference(name);
                        if (value instanceof Map && global.canSetPreference(name)) {
                            prefName_ = name;
                            original = value;
                            break;
                        }
                    }
                    if (prefName_ == null) return;

                    Map<String, Object> map = new HashMap<>();
                    map.put(SENTINEL_KEY, "value");

                    // Control: the global context is already initialized, so
                    // setting a preference on this (UI) thread succeeds.
                    try {
                        controlError_ = global.setPreference(prefName_, map);
                    } finally {
                        global.setPreference(prefName_, original);
                    }

                    // Trigger: a brand new context with its own fresh cache
                    // folder under the configured root, set in the same task.
                    String root = System.getProperty("jcef.test.root_cache_path");
                    CefRequestContextSettings settings = new CefRequestContextSettings();
                    settings.cache_path =
                            new File(root, "pending-" + UUID.randomUUID()).getAbsolutePath();
                    newContext = CefRequestContext.createContext(settings, null);
                    if (newContext != null) {
                        createdContext_ = true;
                        pendingError_ = newContext.setPreference(prefName_, map);
                    }
                } finally {
                    if (newContext != null) newContext.dispose();
                    terminateTest();
                }
            }
        };

        frame.awaitCompletion();

        assertNotNull(prefName_, "no settable dictionary-typed preference found");
        assertEquals(null, controlError_,
                "control: setPreference on the global context failed (" + controlError_ + ")");
        assertTrue(createdContext_, "createContext returned null");
        // setPreference must either succeed (null) or return a non-empty,
        // descriptive message. An empty string is a failure with no description.
        assertTrue(pendingError_ == null || !pendingError_.isEmpty(),
                "setPreference on a pending context returned an empty error string "
                        + "instead of null or a description");
    }

    // getAllPreferences() returns preferences nested by dotted-name segment;
    // collect the full dotted names of every node in the tree.
    @SuppressWarnings("unchecked")
    private static Map<String, Object> flatten(Map<String, Object> map, String prefix) {
        Map<String, Object> out = new HashMap<>();
        for (Map.Entry<String, Object> e : map.entrySet()) {
            String name = prefix + e.getKey();
            out.put(name, e.getValue());
            if (e.getValue() instanceof Map) {
                out.putAll(flatten((Map<String, Object>) e.getValue(), name + "."));
            }
        }
        return out;
    }
}
