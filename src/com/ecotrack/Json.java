package com.ecotrack;

import java.util.*;

/** Tiny JSON reader & writer (no external libraries needed). */
public final class Json {
    private Json() {}

    public static String write(Object o) {
        StringBuilder sb = new StringBuilder();
        append(sb, o);
        return sb.toString();
    }

    private static void append(StringBuilder sb, Object o) {
        if (o == null) sb.append("null");
        else if (o instanceof Double d) sb.append(Double.isFinite(d) ? d : "null");
        else if (o instanceof Float f) sb.append(Float.isFinite(f) ? f : "null");
        else if (o instanceof Number || o instanceof Boolean) sb.append(o);
        else if (o instanceof Enum<?> e) str(sb, e.name());
        else if (o instanceof Map<?, ?> m) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                str(sb, String.valueOf(e.getKey()));
                sb.append(':');
                append(sb, e.getValue());
            }
            sb.append('}');
        } else if (o instanceof Iterable<?> it) {
            sb.append('[');
            boolean first = true;
            for (Object x : it) {
                if (!first) sb.append(',');
                first = false;
                append(sb, x);
            }
            sb.append(']');
        } else if (o instanceof double[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(Double.isFinite(arr[i]) ? arr[i] : "null");
            }
            sb.append(']');
        } else if (o instanceof Model mod) append(sb, mod.toMap());
        else str(sb, String.valueOf(o));
    }

    private static void str(StringBuilder sb, String s) {
        sb.append('"');
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    public static Object parse(String json) {
        Parser p = new Parser(json);
        Object val = p.value();
        p.ws();
        if (!p.eof()) throw new IllegalArgumentException("Unexpected trailing JSON content");
        return val;
    }

    private static final class Parser {
        private final String s;
        private int i = 0;

        Parser(String s) { this.s = Objects.requireNonNull(s, "json"); }
        boolean eof() { return i >= s.length(); }
        void ws() { while (!eof() && Character.isWhitespace(s.charAt(i))) i++; }
        char peek() {
            if (eof()) throw new IllegalArgumentException("Unexpected end of JSON");
            return s.charAt(i);
        }
        char next() {
            char c = peek();
            i++;
            return c;
        }
        void expect(char c) {
            if (next() != c) throw new IllegalArgumentException("Expected '" + c + "' at pos " + (i - 1));
        }

        Object value() {
            ws();
            char c = peek();
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> { match("true"); yield Boolean.TRUE; }
                case 'f' -> { match("false"); yield Boolean.FALSE; }
                case 'n' -> { match("null"); yield null; }
                default -> number();
            };
        }

        Map<String, Object> object() {
            expect('{');
            Map<String, Object> m = new LinkedHashMap<>();
            ws();
            if (peek() == '}') { i++; return m; }
            while (true) {
                ws();
                String k = string();
                ws();
                expect(':');
                m.put(k, value());
                ws();
                char c = next();
                if (c == '}') return m;
                if (c != ',') throw new IllegalArgumentException("Expected ',' or '}' at pos " + (i - 1));
            }
        }

        List<Object> array() {
            expect('[');
            List<Object> list = new ArrayList<>();
            ws();
            if (peek() == ']') { i++; return list; }
            while (true) {
                list.add(value());
                ws();
                char c = next();
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("Expected ',' or ']' at pos " + (i - 1));
            }
        }

        String string() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char e = next();
                    switch (e) {
                        case '"', '\\', '/' -> sb.append(e);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (i + 4 > s.length()) throw new IllegalArgumentException("Invalid unicode escape");
                            sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        default -> throw new IllegalArgumentException("Invalid escape '\\" + e + "'");
                    }
                } else {
                    sb.append(c);
                }
            }
        }

        void match(String kw) {
            if (!s.startsWith(kw, i)) throw new IllegalArgumentException("Expected '" + kw + "' at pos " + i);
            i += kw.length();
        }

        Number number() {
            int start = i;
            if (peek() == '-') i++;
            while (!eof() && Character.isDigit(s.charAt(i))) i++;
            boolean frac = false;
            if (!eof() && s.charAt(i) == '.') {
                frac = true;
                i++;
                while (!eof() && Character.isDigit(s.charAt(i))) i++;
            }
            if (!eof() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                frac = true;
                i++;
                if (!eof() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                while (!eof() && Character.isDigit(s.charAt(i))) i++;
            }
            String raw = s.substring(start, i);
            try {
                return frac ? Double.parseDouble(raw) : Long.parseLong(raw);
            } catch (NumberFormatException e) {
                return Double.parseDouble(raw);
            }
        }
    }

    /** Anything that can turn itself into a JSON object. */
    public interface Model {
        Map<String, Object> toMap();
    }
}
