// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.cef.browser.CefBrowser;
import org.cef.callback.CefJSDialogCallback;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefJSDialogHandlerAdapter;
import org.cef.misc.BoolRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

// Tests the result of CefJSDialogHandler.onJSDialog().
@ExtendWith(TestSetupExtension.class)
class JSDialogSuppressTest {
    private static final String TEST_URL = "https://js-dialog.test/test.html";
    private static final String TEST_CONTENT =
            "<html><body><script>alert('x');document.title='DONE'</script></body></html>";

    // Answers an alert at once, returning true and storing |suppress|, and checks
    // that the page continues.
    private void answerAlert(boolean suppress) {
        int[] dialogs = {0};
        String[] title = {null};
        TestFrame frame = new TestFrame() {
            @Override
            protected void setupTest() {
                client_.addJSDialogHandler(new CefJSDialogHandlerAdapter() {
                    @Override
                    public boolean onJSDialog(CefBrowser browser, String origin_url,
                            JSDialogType dialog_type, String message_text,
                            String default_prompt_text, CefJSDialogCallback callback,
                            BoolRef suppress_message) {
                        dialogs[0]++;
                        callback.Continue(true, "");
                        suppress_message.set(suppress);
                        return true;
                    }
                });
                client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                    @Override
                    public void onTitleChange(CefBrowser browser, String newTitle) {
                        if (!"DONE".equals(newTitle)) return;
                        title[0] = newTitle;
                        terminateTest();
                    }
                });
                addResource(TEST_URL, TEST_CONTENT, "text/html");
                createBrowser(TEST_URL);
                super.setupTest();
            }
        };
        frame.awaitCompletion();
        assertEquals(1, dialogs[0]);
        assertEquals("DONE", title[0]);
    }

    @Test
    void handledDialog() {
        answerAlert(false);
    }

    @Test
    void handledDialogWithSuppressMessage() {
        answerAlert(true);
    }
}
