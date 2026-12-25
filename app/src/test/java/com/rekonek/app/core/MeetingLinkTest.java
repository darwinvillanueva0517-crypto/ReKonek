package com.rekonek.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class MeetingLinkTest {
    @Test
    public void acceptsMeetingCode() {
        assertEquals("https://meet.google.com/abc-defg-hij", MeetingLink.normalize("ABC-DEFG-HIJ"));
    }

    @Test
    public void acceptsRawTenLetters() {
        assertEquals("https://meet.google.com/abc-defg-hij", MeetingLink.normalize("abcdefghij"));
        assertEquals("abc-defg-hij", MeetingLink.extractCode("abcdefghij"));
    }

    @Test
    public void acceptsCodeWithSpaces() {
        assertEquals("https://meet.google.com/abc-defg-hij", MeetingLink.normalize("abc defg hij"));
        assertEquals("abc-defg-hij", MeetingLink.extractCode("abc defg hij"));
    }

    @Test
    public void extractsCodeFromUrl() {
        assertEquals("abc-defg-hij", MeetingLink.extractCode("https://meet.google.com/abc-defg-hij"));
        assertEquals("abc-defg-hij", MeetingLink.extractCode("https://meet.google.com/abc-defg-hij?authuser=0"));
    }

    @Test
    public void acceptsMeetUrlAndKeepsQuery() {
        assertEquals(
                "https://meet.google.com/abc-defg-hij?authuser=0",
                MeetingLink.normalize("https://meet.google.com/abc-defg-hij?authuser=0")
        );
    }

    @Test
    public void rejectsOtherHosts() {
        assertNull(MeetingLink.normalize("https://example.com/abc-defg-hij"));
    }

    @Test
    public void rejectsEmptyValues() {
        assertNull(MeetingLink.normalize("   "));
        assertNull(MeetingLink.extractCode("   "));
    }
}
