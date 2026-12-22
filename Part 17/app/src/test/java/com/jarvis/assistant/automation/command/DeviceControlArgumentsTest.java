package com.jarvis.assistant.automation.command;

import org.junit.Test;
import java.math.BigDecimal;
import static org.junit.Assert.*;

public class DeviceControlArgumentsTest {
    @Test public void validLevelsAndRelativeOperations() {
        for (String tool : new String[]{"set_volume", "set_brightness"}) {
            for (int level = 0; level <= 100; level++) {
                DeviceControlArguments.Control c = DeviceControlArguments.decode(tool, "set", level, null);
                assertNotNull(c);
                assertEquals(level, c.percentage);
                assertEquals(DeviceControlArguments.Operation.SET, c.operation);
            }
            assertEquals(DeviceControlArguments.Operation.INCREASE,
                DeviceControlArguments.decode(tool, "increase", null, null).operation);
            assertEquals(DeviceControlArguments.Operation.DECREASE,
                DeviceControlArguments.decode(tool, "decrease", null, null).operation);
        }
        assertTrue(DeviceControlArguments.decode("set_flashlight", null, null, true).enabled);
        assertFalse(DeviceControlArguments.decode("set_flashlight", null, null, false).enabled);
        assertEquals(25, DeviceControlArguments.decode("set_volume", "set", 25.0, null).percentage);
    }

    @Test public void malformedArgumentsNeverMutate() {
        for (String tool : new String[]{"set_volume", "set_brightness"}) {
            for (Object bad : new Object[]{null, "50", "", true, -1, 101, 0.1, Double.NaN,
                    Double.POSITIVE_INFINITY, new BigDecimal("50.0000000000000000001"), new Object()}) {
                assertNull(DeviceControlArguments.decode(tool, "set", bad, null));
            }
            assertNull(DeviceControlArguments.decode(tool, "increase", 20, null));
            assertNull(DeviceControlArguments.decode(tool, null, 50, null));
            assertNull(DeviceControlArguments.decode(tool, "boost", 50, null));
        }
        for (Object bad : new Object[]{null, "true", "false", 1, 0, new Object()}) {
            assertNull(DeviceControlArguments.decode("set_flashlight", null, null, bad));
        }
        assertNull(DeviceControlArguments.decode("other", "set", 50, true));
    }
}
