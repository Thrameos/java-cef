// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import org.cef.CefApp;
import org.cef.CefApp.CefAppState;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.callback.CefCommandLine;
import org.cef.handler.CefAppHandlerAdapter;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Child process entry point for CefAppLifecycleTest. CefApp is a per-process
// singleton, so each lifecycle scenario needs its own JVM.
public class CefAppLifecycleChild {
    private static final CountDownLatch terminated_ = new CountDownLatch(1);

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        String cachePath = args[1];

        if (!CefApp.startup(new String[0])) {
            System.out.println("RESULT startup-failed");
            System.exit(1);
        }

        CefApp.addAppHandler(new CefAppHandlerAdapter(null) {
            @Override
            public void stateHasChanged(CefAppState state) {
                if (state == CefAppState.TERMINATED) terminated_.countDown();
            }

            @Override
            public boolean onAlreadyRunningAppRelaunch(
                    CefCommandLine command_line, String current_directory) {
                // Handled: don't let Chrome open a default window.
                return true;
            }
        });

        CefSettings settings = new CefSettings();
        settings.windowless_rendering_enabled = true;
        settings.root_cache_path = cachePath;

        switch (mode) {
            case "late-args": {
                CefApp.getInstance();
                CefApp app = CefApp.getInstance(new String[] {"--late-switch"});
                // A later call without args keeps them.
                CefApp.getInstance(settings);
                List<Object> switches = new ArrayList<>();
                app.onBeforeCommandLineProcessing("",
                        (CefCommandLine) Proxy.newProxyInstance(
                                CefCommandLine.class.getClassLoader(),
                                new Class<?>[] {CefCommandLine.class}, (proxy, method, params) -> {
                                    if (method.getName().equals("appendSwitch"))
                                        switches.add(params[0]);
                                    return null;
                                }));
                System.out.println("RESULT " + switches);
                shutdown(app);
                break;
            }
            case "late-settings": {
                // getInstance() first (e.g. to query the version), then pass
                // settings while still in the NEW state.
                CefApp.getInstance();
                CefApp app = CefApp.getInstance(settings);
                System.out.println("STATE " + CefApp.getState());
                app.createClient().dispose();
                System.out.println("RESULT " + CefApp.getState());
                shutdown(app);
                break;
            }
            case "hold": {
                CefApp app = CefApp.getInstance(settings);
                CefClient client = app.createClient();
                System.out.println("READY " + CefApp.getState());
                System.out.flush();
                // Hold the root_cache_path singleton until stdin closes.
                new BufferedReader(new InputStreamReader(System.in)).readLine();
                client.dispose();
                shutdown(app);
                break;
            }
            case "init-fail": {
                CefApp app = CefApp.getInstance(settings);
                String result;
                try {
                    CefClient client = app.createClient();
                    result = "client=" + (client != null);
                } catch (IllegalStateException e) {
                    result = "threw";
                }
                System.out.println("RESULT " + result + " state=" + CefApp.getState());
                System.out.flush();
                System.exit(0);
            }
        }
        System.exit(0);
    }

    private static void shutdown(CefApp app) throws InterruptedException {
        app.dispose();
        if (!terminated_.await(30, TimeUnit.SECONDS)) {
            System.out.println("SHUTDOWN-TIMEOUT");
        }
    }
}
