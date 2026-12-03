// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.network.CefPostData;
import org.cef.network.CefPostDataElement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Vector;

// Exercise element management on standalone post data.
@ExtendWith(TestSetupExtension.class)
class CefPostDataTest {
    private static CefPostDataElement bytes(byte... data) {
        CefPostDataElement element = CefPostDataElement.create();
        element.setToBytes(data.length, data);
        return element;
    }

    @Test
    void newPostDataIsEmptyAndWritable() {
        CefPostData postData = CefPostData.create();
        assertFalse(postData.isReadOnly());
        assertEquals(0, postData.getElementCount());
        postData.dispose();
    }

    @Test
    void getElementsReturnsAddedContentInOrder() {
        CefPostData postData = CefPostData.create();
        CefPostDataElement first = bytes((byte) 1, (byte) 2);
        CefPostDataElement second = CefPostDataElement.create();
        second.setToFile("/no/such/upload.bin");
        assertTrue(postData.addElement(first));
        assertTrue(postData.addElement(second));
        // The same element is not added twice.
        assertFalse(postData.addElement(first));
        assertEquals(2, postData.getElementCount());

        Vector<CefPostDataElement> elements = new Vector<>();
        postData.getElements(elements);
        assertEquals(2, elements.size());
        byte[] out = new byte[2];
        assertEquals(2, elements.get(0).getBytes(out.length, out));
        assertArrayEquals(new byte[] {1, 2}, out);
        assertEquals("/no/such/upload.bin", elements.get(1).getFile());

        for (CefPostDataElement element : elements) element.dispose();
        first.dispose();
        second.dispose();
        postData.dispose();
    }

    @Test
    void removeElementOnlyRemovesContainedElement() {
        CefPostData postData = CefPostData.create();
        CefPostDataElement added = bytes((byte) 1);
        CefPostDataElement other = bytes((byte) 2);
        assertTrue(postData.addElement(added));

        assertFalse(postData.removeElement(other));
        assertEquals(1, postData.getElementCount());
        assertTrue(postData.removeElement(added));
        assertEquals(0, postData.getElementCount());
        assertFalse(postData.removeElement(added));

        added.dispose();
        other.dispose();
        postData.dispose();
    }

    @Test
    void removeElementsClearsAll() {
        CefPostData postData = CefPostData.create();
        CefPostDataElement first = bytes((byte) 1);
        CefPostDataElement second = bytes((byte) 2);
        assertTrue(postData.addElement(first));
        assertTrue(postData.addElement(second));

        postData.removeElements();
        assertEquals(0, postData.getElementCount());

        first.dispose();
        second.dispose();
        postData.dispose();
    }
}
