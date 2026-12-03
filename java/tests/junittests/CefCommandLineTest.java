// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.callback.CefCommandLine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Vector;

// Test CefCommandLine using the browser process command line. The command line
// is only valid during CefAppHandler.onBeforeCommandLineProcessing(), so
// TestSetupExtension forwards it to exerciseCommandLine() during CEF startup
// and the tests check the recorded results.
@ExtendWith(TestSetupExtension.class)
class CefCommandLineTest {
    private static final String SWITCH = "jcef-test-switch";
    private static final String VALUE_SWITCH = "jcef-test-value";
    private static final String VALUE = "first value";
    private static final String MISSING_SWITCH = "jcef-test-missing";
    private static final String ARGUMENT = "jcef-test-argument";

    // Results recorded during startup, keyed by step name.
    private static final Map<String, Object> results_ = new HashMap<>();
    private static boolean browserProcessSeen_ = false;

    // Called by TestSetupExtension. Adds test switches and an argument, checks
    // reset(), then restores the original switches and arguments.
    static synchronized void exerciseCommandLine(String processType, CefCommandLine commandLine) {
        // Only the browser process command line may be modified.
        if (!processType.isEmpty() || browserProcessSeen_) return;
        browserProcessSeen_ = true;

        String program = commandLine.getProgram();
        Map<String, String> switches = commandLine.getSwitches();
        Vector<String> arguments = commandLine.getArguments();
        results_.put("originalHasSwitches", commandLine.hasSwitches());
        results_.put("originalSwitches", switches);
        results_.put("originalHasArguments", commandLine.hasArguments());
        results_.put("originalArguments", arguments);

        try {
            commandLine.appendSwitch(SWITCH);
            commandLine.appendSwitchWithValue(VALUE_SWITCH, VALUE);
            commandLine.appendArgument(ARGUMENT);
            results_.put("hasSwitches", commandLine.hasSwitches());
            results_.put("hasSwitch", commandLine.hasSwitch(SWITCH));
            results_.put("hasValueSwitch", commandLine.hasSwitch(VALUE_SWITCH));
            results_.put("hasMissingSwitch", commandLine.hasSwitch(MISSING_SWITCH));
            results_.put("switchValue", commandLine.getSwitchValue(VALUE_SWITCH));
            results_.put("emptySwitchValue", commandLine.getSwitchValue(SWITCH));
            results_.put("missingSwitchValue", commandLine.getSwitchValue(MISSING_SWITCH));
            results_.put("switches", commandLine.getSwitches());
            results_.put("hasArguments", commandLine.hasArguments());
            results_.put("arguments", commandLine.getArguments());

            // reset() clears switches and arguments but keeps the program.
            commandLine.reset();
            results_.put("resetHasSwitches", commandLine.hasSwitches());
            results_.put("resetSwitches", commandLine.getSwitches());
            results_.put("resetHasArguments", commandLine.hasArguments());
            results_.put("resetArguments", commandLine.getArguments());
            results_.put("resetProgramUnchanged", program.equals(commandLine.getProgram()));
        } finally {
            // Always restore the original switches and arguments, so a failure
            // above can't leave CEF with a modified command line.
            commandLine.reset();
            for (Map.Entry<String, String> entry : switches.entrySet()) {
                if (entry.getValue().isEmpty()) {
                    commandLine.appendSwitch(entry.getKey());
                } else {
                    commandLine.appendSwitchWithValue(entry.getKey(), entry.getValue());
                }
            }
            for (String argument : arguments) commandLine.appendArgument(argument);
            results_.put("restoredSwitches", commandLine.getSwitches());
            results_.put("restoredArguments", commandLine.getArguments());
        }
    }

    private static synchronized Object result(String name) {
        assertTrue(browserProcessSeen_, "onBeforeCommandLineProcessing was not called");
        assertTrue(results_.containsKey(name), name);
        return results_.get(name);
    }

    @Test
    void appendedSwitchesAreReported() {
        assertEquals(true, result("hasSwitches"));
        assertEquals(true, result("hasSwitch"));
        assertEquals(true, result("hasValueSwitch"));
        assertEquals(false, result("hasMissingSwitch"));
        assertEquals(VALUE, result("switchValue"));
        assertEquals("", result("emptySwitchValue"));
        assertEquals("", result("missingSwitchValue"));

        Map<String, String> expected = new HashMap<>(getMap("originalSwitches"));
        expected.put(SWITCH, "");
        expected.put(VALUE_SWITCH, VALUE);
        assertEquals(expected, result("switches"));
    }

    @Test
    void originalSwitchesMatchHasSwitches() {
        // CEF always adds --lang and --disable-features to the browser process
        // command line before this callback (chrome_main_delegate_cef.cc).
        assertFalse(getMap("originalSwitches").isEmpty());
        assertEquals(true, result("originalHasSwitches"));
    }

    @Test
    void appendedArgumentIsReported() {
        Vector<String> expected = new Vector<>(getVector("originalArguments"));
        assertEquals(!expected.isEmpty(), result("originalHasArguments"));
        expected.add(ARGUMENT);
        assertEquals(true, result("hasArguments"));
        assertEquals(expected, result("arguments"));
    }

    @Test
    void resetClearsSwitchesAndArguments() {
        assertEquals(false, result("resetHasSwitches"));
        assertEquals(Collections.emptyMap(), result("resetSwitches"));
        assertEquals(false, result("resetHasArguments"));
        assertEquals(Collections.emptyList(), result("resetArguments"));
        assertEquals(true, result("resetProgramUnchanged"));

        // The original switches and arguments can be appended again.
        assertEquals(result("originalSwitches"), result("restoredSwitches"));
        assertEquals(result("originalArguments"), result("restoredArguments"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> getMap(String name) {
        return (Map<String, String>) result(name);
    }

    @SuppressWarnings("unchecked")
    private static Vector<String> getVector(String name) {
        return (Vector<String>) result(name);
    }
}
