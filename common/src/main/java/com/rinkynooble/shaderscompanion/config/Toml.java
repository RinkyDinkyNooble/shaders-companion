package com.rinkynooble.shaderscompanion.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The part of TOML a settings file uses: {@code [section]} headers, {@code key = value} with booleans, numbers, strings
 * and arrays (on one line or several), and {@code #} comments. Keys come back dotted with their section
 * ({@code farShare.radius}), in the file's order; integers as Long, other numbers as Double. The comment lines before a
 * key or a section header (the text after each {@code #}) are kept as its comment. Anything else throws an
 * IllegalArgumentException that says where and what, in words for the player.
 */
final class Toml {
    /** A file's values by dotted key (in the file's order), and the comment lines before each key and each section header ("[" + section). */
    record Document(Map<String, Object> values, Map<String, List<String>> comments) {
        static final Document EMPTY = new Document(Map.of(), Map.of());
    }

    private static final String OPEN_QUOTES = "the quotes around this text aren't closed";

    private final String text;
    private int pos;

    private Toml(String text) {
        this.text = text;
    }

    static Document parse(String text) {
        return new Toml(text).document();
    }

    private Document document() {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, List<String>> comments = new HashMap<>();
        String section = "";
        while (true) {
            List<String> comment = new ArrayList<>();
            skipBlank(comment);
            if (pos >= text.length()) {
                return new Document(out, comments);
            }
            char c = text.charAt(pos);
            if (c == '[') {
                int end = endOnLine(']');
                if (end < 0) {
                    throw error("a ] is missing after this section's name");
                }
                section = text.substring(pos + 1, end).trim();
                comments.put("[" + section, comment);
                pos = end + 1;
                endOfLine();
                continue;
            }
            String key = key();
            skipSpaces();
            if (pos >= text.length() || text.charAt(pos) != '=') {
                throw error("a = is expected here, between " + key + " and its value");
            }
            pos++;
            skipSpaces();
            Object value = value();
            endOfLine();
            String path = section.isEmpty() ? key : section + "." + key;
            out.put(path, value);
            comments.put(path, comment);
        }
    }

    private String key() {
        if (text.charAt(pos) == '"') {
            return string();
        }
        int start = pos;
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.') {
                pos++;
            } else {
                break;
            }
        }
        if (start == pos) {
            throw error("a setting's name is expected here");
        }
        return text.substring(start, pos);
    }

    private Object value() {
        char c = pos < text.length() ? text.charAt(pos) : '\n';
        if (c == '"') {
            return string();
        }
        if (c == '\'') {
            int end = endOnLine('\'');
            if (end < 0) {
                throw error(OPEN_QUOTES);
            }
            String s = text.substring(pos + 1, end);
            pos = end + 1;
            return s;
        }
        if (c == '[') {
            int start = pos++;
            List<Object> list = new ArrayList<>();
            while (true) {
                skipBlank(null);
                if (pos >= text.length()) {
                    pos = start;
                    throw error("a ] is missing at the end of this list");
                }
                if (text.charAt(pos) == ']') {
                    pos++;
                    return list;
                }
                list.add(value());
                skipBlank(null);
                if (pos < text.length() && text.charAt(pos) == ',') {
                    pos++;
                }
            }
        }
        int start = pos;
        while (pos < text.length() && " \t\r\n,]#".indexOf(text.charAt(pos)) < 0) {
            pos++;
        }
        String word = text.substring(start, pos);
        if (word.equals("true")) {
            return Boolean.TRUE;
        }
        if (word.equals("false")) {
            return Boolean.FALSE;
        }
        try {
            return Long.parseLong(word.replace("_", "").replaceFirst("^\\+", ""));
        } catch (NumberFormatException e) {
            try {
                return Double.parseDouble(word.replace("_", ""));
            } catch (NumberFormatException e2) {
                pos = start;
                throw error(word.isEmpty() ? "a value is expected here" : word + " isn't a value (a text needs quotes around it)");
            }
        }
    }

    private String string() {
        int start = pos++;
        StringBuilder out = new StringBuilder();
        while (pos < text.length() && text.charAt(pos) != '\n') {
            char c = text.charAt(pos++);
            if (c == '"') {
                return out.toString();
            }
            if (c == '\\' && pos < text.length()) {
                char e = text.charAt(pos++);
                switch (e) {
                    case 'n' -> out.append('\n');
                    case 't' -> out.append('\t');
                    case 'r' -> out.append('\r');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'u' -> {
                        try {
                            out.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                        } catch (NumberFormatException | StringIndexOutOfBoundsException wrong) {
                            throw error("four digits (0 to 9, A to F) are expected here");
                        }
                        pos += 4;
                    }
                    default -> out.append(e);
                }
            } else {
                out.append(c);
            }
        }
        pos = start;
        throw error(OPEN_QUOTES);
    }

    /** Where the next of these characters is on this line, after the one here; -1 when there is none. */
    private int endOnLine(char c) {
        int end = text.indexOf(c, pos + 1);
        int line = text.indexOf('\n', pos);
        return line >= 0 && end > line ? -1 : end;
    }

    /** Spaces, tabs, line ends and comments; each comment's text into comments (if not null). */
    private void skipBlank(List<String> comments) {
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c == '#') {
                int start = pos + 1;
                while (pos < text.length() && text.charAt(pos) != '\n') {
                    pos++;
                }
                if (comments != null) {
                    int end = pos > start && text.charAt(pos - 1) == '\r' ? pos - 1 : pos;
                    comments.add(text.substring(start, end));
                }
            } else if (Character.isWhitespace(c) || c == '﻿') {
                pos++;
            } else {
                return;
            }
        }
    }

    private void skipSpaces() {
        while (pos < text.length() && (text.charAt(pos) == ' ' || text.charAt(pos) == '\t')) {
            pos++;
        }
    }

    private void endOfLine() {
        skipSpaces();
        if (pos < text.length() && text.charAt(pos) == '#') {
            while (pos < text.length() && text.charAt(pos) != '\n') {
                pos++;
            }
        }
        if (pos < text.length() && text.charAt(pos) != '\n' && text.charAt(pos) != '\r') {
            throw error("there is more on this line than a setting and its value");
        }
    }

    private IllegalArgumentException error(String what) {
        String before = text.substring(0, Math.min(pos, text.length()));
        long line = 1 + before.chars().filter(c -> c == '\n').count();
        int column = before.length() - before.lastIndexOf('\n');
        return new IllegalArgumentException("line " + line + ", column " + column + ": " + what);
    }

    /** A value as TOML writes it. */
    static String value(Object value) {
        if (value instanceof String s) {
            StringBuilder out = new StringBuilder("\"");
            for (char c : s.toCharArray()) {
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\t' -> out.append("\\t");
                    case '\r' -> out.append("\\r");
                    case '\b' -> out.append("\\b");
                    case '\f' -> out.append("\\f");
                    default -> {
                        if (c < 0x20 || c == 0x7f) {
                            out.append(String.format("\\u%04X", (int) c));
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
            return out.append('"').toString();
        }
        if (value instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object o : list) {
                parts.add(value(o));
            }
            return "[" + String.join(", ", parts) + "]";
        }
        return String.valueOf(value);
    }
}
