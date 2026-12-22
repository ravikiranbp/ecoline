package com.store.catalog;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SearchTextTests {
    @Test
    void normalisesDigitsAccentsAndArabicVariants() {
        assertEquals("iphone 15", SearchText.normalize("  ايفون ١٥ "));
        assertEquals("iphone 15", SearchText.normalize("الآيفون ۱۵"));
        assertEquals("laptop dell", SearchText.normalize("لاب توب ديل"));
        assertEquals("headphone", SearchText.normalize("سمّاعة"));
        assertEquals("smartwatch samsung", SearchText.normalize("ساعة ذكية سامسونج"));
        assertEquals("cafe usb-c", SearchText.normalize("Café USB-C"));
        assertEquals("monitor 27", SearchText.normalize("MONITOR 27"));
        assertEquals("microphone usb", SearchText.normalize("ميكروفون usb"));
    }

    @Test
    void leavesUnknownArabicWordsAndPartsOfWordsAlone() {
        assertEquals("مرحبا", SearchText.normalize("مرحبا"));
        assertEquals("مديل", SearchText.normalize("مديل"));
    }
}
