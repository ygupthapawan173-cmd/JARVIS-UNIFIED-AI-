package com.jarvis.assistant.automation.accessibility;

import org.junit.Test;
import static org.junit.Assert.*;

public class PhoneUiPolicyTest {
    @Test public void fieldsAndWindowIdentity() {
        for (String value : new String[]{"OTP", "pinInput", "com.bank:id/upi_pin", "Password", "verification code", "CVV", "ఓటీపీ"})
            assertTrue(value, PhoneUiPolicy.secret(value));
        for (String value : new String[]{"Shopping", "Message", "Search", "Spin", "Pineapple"})
            assertFalse(value, PhoneUiPolicy.secret(value));
        assertTrue(PhoneUiPolicy.sameWindow("app", 2, "app", 2));
        assertFalse(PhoneUiPolicy.sameWindow("app", 2, "app", 3));
        assertFalse(PhoneUiPolicy.sameWindow("app", 2, "other", 2));
        assertFalse(PhoneUiPolicy.sameWindow("", -1, "", -1));
    }
    @Test public void directionMustMatchObservedAxis() {
        assertTrue(PhoneUiPolicy.moved("up", 0, -2));
        assertTrue(PhoneUiPolicy.moved("down", 0, 2));
        assertTrue(PhoneUiPolicy.moved("left", -1, 0));
        assertTrue(PhoneUiPolicy.moved("right", 1, 0));
        assertFalse(PhoneUiPolicy.moved("left", 0, -2));
        assertFalse(PhoneUiPolicy.moved("down", 0, -2));
        assertFalse(PhoneUiPolicy.moved("up", 0, 0));
        assertFalse(PhoneUiPolicy.moved("unknown", 42, 42));
    }
}
