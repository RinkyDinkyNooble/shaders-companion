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
 * key or a section header (the text after each {@code #}) are kept as its comment. Anything else throws, and the caller
 * falls back to the defaults.
 */
final class Toml {
    /** A file's values by dotted key (in the file's order), and the comment lines before each key and each section header ("[" + section). */
    record Document(Map<String, Object> values, Map<String, List<String>> comments) {
        static final Document EMPTY = new Document(Map.of(), Map.of());
    }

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
                pos++;
                int end = text.indexOf(']', pos);
                if (end < 0) {
                    throw error("unclosed section header");
                }
                section = text.substring(pos, end).trim();
                comments.put("[" + section, comment);
                pos = end + 1;
                endOfLine();
                continue;
            }
            String key = key();
            skipSpaces();
            if (pos >= text.length() || text.charAt(pos) != '=') {
                throw error("expected = after " + key);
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
            throw error("expected a key");
        }
        return text.substring(start, pos);
    }

    private Object value() {
        if (pos >= text.length()) {
            throw error("expected a value");
        }
        char c = text.charAt(pos);
        if (c == '"') {
            return string();
        }
        if (c == '\'') {
            int end = text.indexOf('\'', pos + 1);
            if (end < 0) {
                throw error("unclosed string");
            }
            String s = text.substring(pos + 1, end);
            pos = end + 1;
            return s;
        }
        if (c == '[') {
            pos++;
            List<Object> list = new ArrayList<>();
            while (true) {
                skipBlank(null);
                if (pos >= text.length()) {
                    throw error("unclosed array");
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
                throw error("unknown value " + word);
            }
        }
    }

    private String string() {
        pos++;
        StringBuilder out = new StringBuilder();
        while (pos < text.length()) {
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
                        out.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                        pos += 4;
                    }
                    default -> out.append(e);
                }
            } else {
                out.append(c);
            }
        }
        throw error("unclosed string");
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
            throw error("unexpected text after a value");
        }
    }

    private IllegalArgumentException error(String what) {
        int line = 1;
        for (int i = 0; i < Math.min(pos, text.length()); i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return new IllegalArgumentException(what + " (line " + line + ")");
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
