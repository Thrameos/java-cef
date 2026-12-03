// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import org.cef.CefBrowserSettings;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

// Test the CefBrowserSettings value object.
class CefBrowserSettingsTest {
    // Returns a non-default value for a settings field.
    private static Object changedValue(Field field) {
        Class<?> type = field.getType();
        if (type == boolean.class) return true;
        if (type == int.class) return 7;
        throw new AssertionError("Unhandled field type: " + field);
    }

    @Test
    void cloneCopiesEveryField() throws Exception {
        CefBrowserSettings settings = new CefBrowserSettings();
        CefBrowserSettings defaults = new CefBrowserSettings();
        int fields = 0;
        for (Field field : CefBrowserSettings.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            field.set(settings, changedValue(field));
            assertNotEquals(field.get(defaults), field.get(settings), field.getName());
            ++fields;
        }
        assertNotEquals(0, fields);

        CefBrowserSettings copy = settings.clone();
        assertNotSame(settings, copy);
        for (Field field : CefBrowserSettings.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            assertEquals(field.get(settings), field.get(copy), field.getName());
            // The copy is independent of the original.
            field.set(copy, field.get(defaults));
            assertEquals(changedValue(field), field.get(settings), field.getName());
        }
    }
}
