package com.rinkynooble.shaderscompanion.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The part of TOML a settings file uses: {@code [section]} headers, {@code key = value} with booleans, integers, strings
 * and arrays (on one line or several), and {@code #} comments. Keys come back dotted with their section
 * ({@code farShare.radius}); integers as Long. Anything else throws, and the caller falls back to the defaults.
 */
final class Toml {
    private final String text;
    private int pos;

    private Toml(String text) {
        this.text = text;
    }

    static Map<String, Object> parse(String text) {
        return new Toml(text).document();
    }

    private Map<String, Object> document() {
        Map<String, Object> out = new LinkedHashMap<>();
        String section = "";
        while (true) {
            skipBlank();
            if (pos >= text.length()) {
                return out;
            }
            char c = text.charAt(pos);
            if (c == '[') {
                pos++;
                int end = text.indexOf(']', pos);
                if (end < 0) {
                    throw error("unclosed section header");
                }
                section = text.substring(pos, end).trim();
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
            out.put(section.isEmpty() ? key : section + "." + key, value);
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
                skipBlank();
                if (pos >= text.length()) {
                    throw error("unclosed array");
                }
                if (text.charAt(pos) == ']') {
                    pos++;
                    return list;
                }
                list.add(value());
                skipBlank();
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

    /** Spaces, tabs, line ends and comments. */
    private void skipBlank() {
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c == '#') {
                while (pos < text.length() && text.charAt(pos) != '\n') {
                    pos++;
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
                    default -> out.append(c);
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
