package at.esoren.vystormchat.history;

/** Text measuring for the chat HUD: the window is 176 px wide and draws in Minecraft's default font. Pure. May be used on any thread. */
final class HudText {
    /** Usable width of one HUD row (176 px minus both paddings). */
    static final int ROW = 160;

    private HudText() {}

    /** Advance of one character in the default font (glyph width + 1). */
    static int advance(int c) {
        if (c == ' ') return 4;
        if ("!',.:;i|".indexOf(c) >= 0 || c == 0xB7) return 2;
        if (c == 'l' || c == '`') return 3;
        if (c == 'I' || c == 't' || c == '[' || c == ']') return 4;
        if ("\"()*<>fk{}".indexOf(c) >= 0) return 5;
        if (c == '@' || c == '~') return 7;
        if (c >= 0x2E80) return 9;
        return 6;
    }

    static int width(String text) {
        int w = 0;
        for (int i = 0; i < text.length(); ) { int cp = text.codePointAt(i); w += advance(cp); i += Character.charCount(cp); }
        return w;
    }

    /** The text cut to {@code pixels}, ending in ".." when it was shortened. Never splits a surrogate pair. */
    static String fit(String text, int pixels) {
        if (text == null) return "";
        if (width(text) <= pixels) return text;
        int limit = pixels - width("..");
        StringBuilder out = new StringBuilder();
        int w = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int a = advance(cp);
            if (w + a > limit) break;
            out.appendCodePoint(cp);
            w += a;
            i += Character.charCount(cp);
        }
        return out.toString().stripTrailing() + "..";
    }

    /** The first {@code max} characters of a channel name, for tabs. */
    static String shortName(String label, int max) {
        String clean = label == null ? "" : label.strip();
        int end = clean.offsetByCodePoints(0, Math.min(max, clean.codePointCount(0, clean.length())));
        return clean.substring(0, end);
    }
}
