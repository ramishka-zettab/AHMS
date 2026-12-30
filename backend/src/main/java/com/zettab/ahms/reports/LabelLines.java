package com.zettab.ahms.reports;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.text.AttributedString;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cuts a label value into lines that fit, measured with the fonts it is printed in. JasperReports' own wrapping
 * lets a Sinhala line with a zero-width joiner run off the page, so the label does not use it (AHMS-121).
 */
final class LabelLines {

    private static final char JOINER = '\u200D';
    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);
    // The order of the "AHMS Label" font set in reports/fonts.xml: each character takes the first font that has it.
    private static final List<Font> REGULAR = load("Regular");
    private static final List<Font> BOLD = load("Bold");

    private LabelLines() {
    }

    static List<String> wrap(String value, boolean bold, float size, int width) {
        List<Font> fonts = bold ? BOLD : REGULAR;
        List<String> lines = new ArrayList<>();
        String line = "";
        for (String word : value.strip().split("\\s+")) {
            String longer = line.isEmpty() ? word : line + " " + word;
            if (advance(longer, fonts, size) <= width) {
                line = longer;
                continue;
            }
            if (!line.isEmpty()) {
                lines.add(line);
            }
            line = word;
            while (advance(line, fonts, size) > width) {
                int cut = cut(line, fonts, size, width);
                if (cut >= line.length()) {
                    break;
                }
                lines.add(line.substring(0, cut));
                line = line.substring(cut);
            }
        }
        lines.add(line);
        return lines;
    }

    /** Where to break a word too wide for one line: after the last whole character that fits, never at a joiner. */
    private static int cut(String word, List<Font> fonts, float size, int width) {
        BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        characters.setText(word);
        int fits = 0;
        for (int end = characters.next(); end != BreakIterator.DONE; end = characters.next()) {
            if (word.charAt(end - 1) == JOINER || (end < word.length() && word.charAt(end) == JOINER)) {
                continue;
            }
            if (advance(word.substring(0, end), fonts, size) > width) {
                return fits > 0 ? fits : end;
            }
            fits = end;
        }
        return word.length();
    }

    /** The height a line needs at this size, whichever of the fonts its characters are taken from. */
    static int height(boolean bold, float size) {
        float ascent = 0;
        float below = 0;
        for (Font font : bold ? BOLD : REGULAR) {
            var metrics = font.deriveFont(size).getLineMetrics("A", CONTEXT);
            ascent = Math.max(ascent, metrics.getAscent());
            below = Math.max(below, metrics.getDescent() + metrics.getLeading());
        }
        // The tallest ascent and the deepest descent may come from different fonts on one line.
        return (int) Math.ceil(ascent + below) + 1;
    }

    private static float advance(String text, List<Font> fonts, float size) {
        if (text.isEmpty()) {
            return 0;
        }
        AttributedString styled = new AttributedString(text);
        Font font = fonts.getFirst();
        for (int i = 0; i < text.length(); i += Character.charCount(text.codePointAt(i))) {
            int point = text.codePointAt(i);
            // A joiner or other invisible character stays in the font of the character before it.
            if (Character.getType(point) != Character.FORMAT) {
                font = fonts.stream().filter(candidate -> candidate.canDisplay(point)).findFirst()
                    // The message stays fixed: the value may name a patient.
                    .orElseThrow(() -> new IllegalArgumentException("a label value has a character no font can print"));
            }
            styled.addAttribute(TextAttribute.FONT, font.deriveFont(size), i, i + Character.charCount(point));
        }
        return new TextLayout(styled.getIterator(), CONTEXT).getAdvance();
    }

    private static List<Font> load(String weight) {
        return List.of("NotoSans", "NotoSansSinhala", "NotoSansTamil").stream().map(family -> {
            String path = "/reports/fonts/" + family + "-" + weight + ".ttf";
            try (InputStream in = LabelLines.class.getResourceAsStream(path)) {
                return Font.createFont(Font.TRUETYPE_FONT, in);
            } catch (FontFormatException e) {
                throw new IllegalStateException("font " + path + " could not be read", e);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).toList();
    }
}
