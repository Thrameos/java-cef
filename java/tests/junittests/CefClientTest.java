// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.callback.CefNative;
import org.cef.handler.CefContextMenuHandler;
import org.cef.handler.CefDialogHandler;
import org.cef.handler.CefDisplayHandler;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefDownloadHandler;
import org.cef.handler.CefDragHandler;
import org.cef.handler.CefFocusHandler;
import org.cef.handler.CefJSDialogHandler;
import org.cef.handler.CefKeyboardHandler;
import org.cef.handler.CefLifeSpanHandler;
import org.cef.handler.CefLoadHandler;
import org.cef.handler.CefPrintHandler;
import org.cef.handler.CefRequestHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

// Test handler registration and callback forwarding in CefClient.
@ExtendWith(TestSetupExtension.class)
class CefClientTest {
    private static final List<Class<?>> HANDLERS = Arrays.asList(CefContextMenuHandler.class,
            CefDialogHandler.class, CefDisplayHandler.class, CefDownloadHandler.class,
            CefDragHandler.class, CefFocusHandler.class, CefJSDialogHandler.class,
            CefKeyboardHandler.class, CefLifeSpanHandler.class, CefLoadHandler.class,
            CefPrintHandler.class, CefRequestHandler.class);

    // Callbacks that CefClient forwards even without a Java browser.
    private static final Set<String> NULL_BROWSER_CALLBACKS =
            new HashSet<>(Arrays.asList("onBeforeDownload", "onDownloadUpdated",
                    "onCertificateError", "onRenderProcessTerminated"));

    private static final class Call {
        final Method method;
        final Object[] args;

        Call(Method method, Object[] args) {
            this.method = method;
            this.args = args == null ? new Object[0] : args;
        }
    }

    // Returns an instance of |type| whose methods return default values.
    private static Object stub(Class<?> type) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> objectMethod(proxy, method, args, type));
    }

    private static Object objectMethod(Object proxy, Method method, Object[] args, Class<?> type) {
        switch (method.getName()) {
            case "equals":
                return proxy == args[0];
            case "hashCode":
                return System.identityHashCode(proxy);
            case "toString":
                return type.getSimpleName() + "@" + System.identityHashCode(proxy);
            default:
                return defaultValue(method.getReturnType());
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0.0;
        return null;
    }

    // Returns a value of |type| that differs from other arguments and defaults.
    private static Object sentinel(Class<?> type, int index) {
        if (type == boolean.class) return index % 2 == 0;
        if (type == int.class) return 100 + index;
        if (type == long.class) return 1000L + index;
        if (type == double.class) return 10.5 + index;
        if (type == String.class) return "arg" + index;
        if (type.isEnum()) {
            Object[] values = type.getEnumConstants();
            return values[values.length - 1];
        }
        if (type.isArray()) return Array.newInstance(type.getComponentType(), 1);
        if (type.isInterface()) return stub(type);
        try {
            Constructor<?> constructor = type.getConstructor();
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    // Returns the callback methods of a handler interface.
    private static List<Method> callbacks(Class<?> type) {
        List<Method> methods = new ArrayList<>();
        for (Method method : type.getMethods()) {
            // Native object bookkeeping is not a callback.
            if (method.getDeclaringClass() != CefNative.class) methods.add(method);
        }
        return methods;
    }

    private static void assertArgs(Object[] expected, Object[] actual, String name) {
        assertEquals(expected.length, actual.length, name);
        for (int i = 0; i < expected.length; ++i) {
            if (expected[i] instanceof Number || expected[i] instanceof Boolean) {
                assertEquals(expected[i], actual[i], name + " argument " + i);
            } else {
                assertSame(expected[i], actual[i], name + " argument " + i);
            }
        }
    }

    private static Object invoke(Method method, Object target, Object[] args) throws Exception {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception) throw(Exception) e.getCause();
            throw e;
        }
    }

    private static void register(CefClient client, Class<?> type, Object handler) throws Exception {
        String name = type.getSimpleName().substring("Cef".length());
        if (handler == null) {
            CefClient.class.getMethod("remove" + name).invoke(client);
        } else {
            assertSame(
                    client, CefClient.class.getMethod("add" + name, type).invoke(client, handler));
        }
    }

    // Calls every method of every handler type through |client| and checks what arrives.
    private static void checkHandlers(boolean withBrowser) throws Exception {
        CefBrowser browser = (CefBrowser) Proxy.newProxyInstance(CefBrowser.class.getClassLoader(),
                new Class<?>[] {CefBrowser.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getUIComponent")) return new JPanel();
                    return objectMethod(proxy, method, args, CefBrowser.class);
                });
        CefClient client = CefApp.getInstance().createClient();
        try {
            for (Class<?> type : HANDLERS) {
                List<Call> calls = new ArrayList<>();
                List<Object> results = new ArrayList<>();
                Object handler = Proxy.newProxyInstance(
                        type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
                            if (method.getDeclaringClass() == Object.class) {
                                return objectMethod(proxy, method, args, type);
                            }
                            calls.add(new Call(method, args));
                            Object result = sentinel(method.getReturnType(), -1);
                            if (method.getReturnType() == boolean.class) result = true;
                            results.add(result);
                            return result;
                        });
                register(client, type, handler);
                for (Method method : callbacks(type)) {
                    String name = type.getSimpleName() + "." + method.getName();
                    Class<?>[] params = method.getParameterTypes();
                    Object[] args = new Object[params.length];
                    for (int i = 0; i < params.length; ++i) {
                        args[i] = params[i] == CefBrowser.class ? (withBrowser ? browser : null)
                                                                : sentinel(params[i], i);
                    }
                    calls.clear();
                    results.clear();
                    Object returned = invoke(method, client, args);
                    boolean forwarded =
                            withBrowser || NULL_BROWSER_CALLBACKS.contains(method.getName());
                    if (!forwarded) {
                        assertTrue(calls.isEmpty(), name + " forwarded without a browser");
                        continue;
                    }
                    assertEquals(1, calls.size(), name + " was not forwarded once");
                    assertEquals(method, calls.get(0).method, name);
                    assertArgs(args, calls.get(0).args, name);
                    if (method.getReturnType() != void.class) {
                        Object expected = results.get(0);
                        if (expected instanceof Boolean) {
                            assertEquals(expected, returned, name + " result");
                        } else {
                            assertSame(expected, returned, name + " result");
                        }
                    }
                }

                // Removed handlers receive nothing.
                register(client, type, null);
                calls.clear();
                for (Method method : callbacks(type)) {
                    Class<?>[] params = method.getParameterTypes();
                    Object[] args = new Object[params.length];
                    for (int i = 0; i < params.length; ++i) {
                        args[i] = params[i] == CefBrowser.class ? browser : sentinel(params[i], i);
                    }
                    invoke(method, client, args);
                }
                assertTrue(calls.isEmpty(), type.getSimpleName() + " called after removal");
            }
        } finally {
            client.dispose();
        }
    }

    @Test
    void forwardsEveryCallbackToRegisteredHandlers() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                checkHandlers(true);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void forwardsOnlyBrowserIndependentCallbacksWithoutBrowser() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                checkHandlers(false);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void firstHandlerStaysRegisteredUntilRemoved() throws Exception {
        CefBrowser browser = (CefBrowser) stub(CefBrowser.class);
        SwingUtilities.invokeAndWait(() -> {
            CefClient client = CefApp.getInstance().createClient();
            List<String> titles = new ArrayList<>();
            CefDisplayHandlerAdapter first = new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles.add("first:" + title);
                }
            };
            CefDisplayHandlerAdapter second = new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles.add("second:" + title);
                }
            };
            try {
                client.addDisplayHandler(first);
                // A second registration is ignored while a handler is set.
                client.addDisplayHandler(second);
                client.onTitleChange(browser, "a");
                client.removeDisplayHandler();
                client.onTitleChange(browser, "b");
                client.addDisplayHandler(second);
                client.onTitleChange(browser, "c");
                assertEquals(Arrays.asList("first:a", "second:c"), titles);
            } finally {
                client.dispose();
            }
        });
    }

    @Test
    void disposedClientBlocksPopups() throws Exception {
        CefBrowser browser = (CefBrowser) stub(CefBrowser.class);
        SwingUtilities.invokeAndWait(() -> {
            CefClient client = CefApp.getInstance().createClient();
            try {
                assertFalse(client.onBeforePopup(browser, null, "https://popup.test/", ""));
                assertFalse(client.onOpenURLFromTab(browser, null, "https://popup.test/", true));
            } finally {
                client.dispose();
            }
            assertTrue(client.onBeforePopup(browser, null, "https://popup.test/", ""));
            assertTrue(client.onOpenURLFromTab(browser, null, "https://popup.test/", true));
        });
    }
}
