package com.store.catalog;

import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.store.common.PhoneNumbers;

/**
 * Normalises what shoppers type into the search box: Arabic-Indic digits become 0-9, accents and Arabic
 * diacritics/tatweel are removed, Arabic letter variants are unified (أ إ آ → ا, ة → ه, ى → ي), and common Arabic
 * shopping words and brand names are translated to the English terms used in product names (لابتوب → laptop).
 */
final class SearchText {
    private static final Pattern MARKS = Pattern.compile("[\\p{Mn}\\u0640]");
    /** Arabic term (already normalised) → English search term. Multi-word terms are matched first. */
    private static final Map<String, String> ARABIC_TERMS = Map.ofEntries(
            Map.entry("لاب توب", "laptop"), Map.entry("لابتوب", "laptop"), Map.entry("حاسوب", "laptop"),
            Map.entry("كمبيوتر", "computer"), Map.entry("ايفون", "iphone"), Map.entry("ايباد", "ipad"),
            Map.entry("ماك بوك", "macbook"), Map.entry("ماكبوك", "macbook"), Map.entry("ابل", "apple"),
            Map.entry("سامسونج", "samsung"), Map.entry("سامسونغ", "samsung"), Map.entry("شاومي", "xiaomi"),
            Map.entry("هواوي", "huawei"), Map.entry("لينوفو", "lenovo"), Map.entry("ديل", "dell"),
            Map.entry("سوني", "sony"), Map.entry("ال جي", "lg"), Map.entry("اسوس", "asus"), Map.entry("لوجيتك", "logitech"),
            Map.entry("جوال", "phone"), Map.entry("موبايل", "phone"), Map.entry("هاتف", "phone"), Map.entry("تلفون", "phone"),
            Map.entry("سماعات", "headphone"), Map.entry("سماعه", "headphone"), Map.entry("ايربودز", "earbuds"),
            Map.entry("مكبر صوت", "speaker"), Map.entry("سبيكر", "speaker"), Map.entry("ساوند بار", "soundbar"),
            Map.entry("مايكروفون", "microphone"), Map.entry("ميكروفون", "microphone"), Map.entry("مايك", "microphone"),
            Map.entry("تلفزيون", "tv"), Map.entry("تلفاز", "tv"), Map.entry("شاحن", "charger"),
            Map.entry("كيبل", "cable"), Map.entry("كابل", "cable"), Map.entry("شاشه", "monitor"), Map.entry("ماوس", "mouse"),
            Map.entry("فاره", "mouse"), Map.entry("لوحه مفاتيح", "keyboard"), Map.entry("كيبورد", "keyboard"),
            Map.entry("راوتر", "router"), Map.entry("طابعه", "printer"), Map.entry("تابلت", "tablet"),
            Map.entry("كاميرا", "camera"), Map.entry("ساعه ذكيه", "smartwatch"), Map.entry("ساعه", "watch"),
            Map.entry("باور بانك", "power bank"), Map.entry("هارد", "drive"), Map.entry("فلاش", "flash"));
    private static final List<Map.Entry<Pattern, String>> REPLACEMENTS = ARABIC_TERMS.entrySet().stream()
            .sorted(Comparator.comparingInt((Map.Entry<String, String> entry) -> entry.getKey().length()).reversed())
            .map(entry -> Map.entry(Pattern.compile("(?<![\\p{L}\\p{N}])(?:ال)?" + Pattern.quote(entry.getKey())
                    + "(?![\\p{L}\\p{N}])"), entry.getValue()))
            .toList();

    private SearchText() {}

    static String normalize(String query) {
        if (query == null) return "";
        var text = Normalizer.normalize(PhoneNumbers.asciiDigits(query), Normalizer.Form.NFKD);
        text = MARKS.matcher(text).replaceAll("");
        text = text.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ٱ', 'ا')
                .replace('ة', 'ه').replace('ى', 'ي').replace('ؤ', 'و').replace('ئ', 'ي');
        text = text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        for (var replacement : REPLACEMENTS) {
            text = replacement.getKey().matcher(text).replaceAll(Matcher.quoteReplacement(replacement.getValue()));
        }
        return text;
    }
}
