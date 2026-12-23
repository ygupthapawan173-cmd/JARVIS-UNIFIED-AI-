package com.jarvis.assistant.automation.command

import org.junit.Assert.*
import org.junit.Test

class PhoneNavigationTest {
    @Test fun explicitMixedLanguageDirectionsOnly() {
        fun route(s: String) = CommandParser.directCommand(CommandParser.parse(s), "scroll_screen")
        assertEquals(JarvisCommand.Scroll("up"), route("Jarvis paiki scroll cheyyi"))
        assertEquals(JarvisCommand.Scroll("down"), route("కిందకి స్క్రోల్ చేయి"))
        assertEquals(JarvisCommand.Scroll("right"), route("scroll కుడికి"))
        assertEquals(JarvisCommand.Scroll("left"), route("ఎడమవైపు scroll cheyandi"))
        assertEquals(JarvisCommand.Back, CommandParser.parse("venakki vellu").command)
        assertNull(route("don't scroll right"))
        assertNull(route("కిందకి స్క్రోల్ చేయొద్దు"))
        assertNull(route("scroll down then open Maps"))
        assertTrue(CommandParser.controlVerified("Screen scroll observed."))
        assertFalse(CommandParser.controlVerified("Navigation requested."))
    }
}
