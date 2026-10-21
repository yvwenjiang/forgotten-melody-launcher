package com.forgottenmelody.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 零依赖的极简 JSON 解析器（递归下降）。
 *
 * <p>白皮书要求最终体积 &lt; 1 MB，不引入第三方 JSON 库。本解析器覆盖启动器
 * 所需的全部 JSON 形态：Mojang 认证响应、versions 清单、版本 JSON、资源索引。
 * 支持对象、数组、字符串（含 Unicode 转义与代理对）、数字、true/false/null。
 */
public final class Json {

    private Json() {
    }

    public static Object parse(String text) {
        if (text == null) {
            return null;
        }
        Parser p = new Parser(text);
        Object value = p.parseValue();
        p.skipWs();
        if (!p.eof()) {
            throw new IllegalArgumentException("JSON 解析失败：位置 " + p.pos() + " 存在多余内容");
        }
        return value;
    }

    // ---- 类型访问器 ----

    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(Object o) {
        return (o instanceof Map) ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object o) {
        return (o instanceof List) ? (List<Object>) o : null;
    }

    public static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    public static String str(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }

    public static double num(Object o, double def) {
        if (o instanceof Number) {
            return ((Number) o).doubleValue();
        }
        if (o instanceof String) {
            try {
                return Double.parseDouble((String) o);
            } catch (NumberFormatException ignored) {
                // 回退默认值
            }
        }
        return def;
    }

    public static long lng(Object o, long def) {
        return (long) num(o, def);
    }

    public static boolean bool(Object o, boolean def) {
        return o instanceof Boolean ? (Boolean) o : def;
    }

    // ---- 解析器实现 ----

    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) {
            this.s = s;
        }

        int pos() {
            return i;
        }

        boolean eof() {
            return i >= s.length();
        }

        char peek() {
            return i < s.length() ? s.charAt(i) : '\0';
        }

        void skipWs() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    i++;
                } else {
                    break;
                }
            }
        }

        Object parseValue() {
            skipWs();
            char c = peek();
            if (c == '{') {
                return object();
            }
            if (c == '[') {
                return array();
            }
            if (c == '"') {
                return string();
            }
            if (c == 't') {
                expect("true");
                return Boolean.TRUE;
            }
            if (c == 'f') {
                expect("false");
                return Boolean.FALSE;
            }
            if (c == 'n') {
                expect("null");
                return null;
            }
            return number();
        }

        void expect(String word) {
            for (int k = 0; k < word.length(); k++) {
                if (peek() != word.charAt(k)) {
                    throw error("期望 " + word);
                }
                i++;
            }
        }

        Map<String, Object> object() {
            i++; // 跳过 '{'
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            skipWs();
            if (peek() == '}') {
                i++;
                return m;
            }
            while (true) {
                skipWs();
                String key = string();
                skipWs();
                if (peek() != ':') {
                    throw error("期望 ':'");
                }
                i++;
                m.put(key, parseValue());
                skipWs();
                char c = peek();
                if (c == ',') {
                    i++;
                    continue;
                }
                if (c == '}') {
                    i++;
                    return m;
                }
                throw error("期望 ',' 或 '}'");
            }
        }

        List<Object> array() {
            i++; // 跳过 '['
            List<Object> l = new ArrayList<Object>();
            skipWs();
            if (peek() == ']') {
                i++;
                return l;
            }
            while (true) {
                l.add(parseValue());
                skipWs();
                char c = peek();
                if (c == ',') {
                    i++;
                    continue;
                }
                if (c == ']') {
                    i++;
                    return l;
                }
                throw error("期望 ',' 或 ']'");
            }
        }

        String string() {
            if (peek() != '"') {
                throw error("期望字符串");
            }
            i++;
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                char e = s.charAt(i++);
                switch (e) {
                    case '"':
                        sb.append('"');
                        break;
                    case '\\':
                        sb.append('\\');
                        break;
                    case '/':
                        sb.append('/');
                        break;
                    case 'b':
                        sb.append('\b');
                        break;
                    case 'f':
                        sb.append('\f');
                        break;
                    case 'n':
                        sb.append('\n');
                        break;
                    case 'r':
                        sb.append('\r');
                        break;
                    case 't':
                        sb.append('\t');
                        break;
                    case 'u':
                        sb.append(unicode());
                        break;
                    default:
                        sb.append(e);
                }
            }
            throw error("字符串未闭合");
        }

        char unicode() {
            if (i + 4 > s.length()) {
                throw error("非法 \\u 转义");
            }
            int cp = Integer.parseInt(s.substring(i, i + 4), 16);
            i += 4;
            // 代理对：\uD800-\uDBFF 后跟 \uDC00-\uDFFF
            if (cp >= 0xD800 && cp <= 0xDBFF && i + 6 <= s.length()
                    && s.charAt(i) == '\\' && s.charAt(i + 1) == 'u') {
                int lo = Integer.parseInt(s.substring(i + 2, i + 6), 16);
                if (lo >= 0xDC00 && lo <= 0xDFFF) {
                    cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
                    i += 6;
                }
            }
            return (char) cp;
        }

        Object number() {
            int start = i;
            while (i < s.length()) {
                char c = s.charAt(i);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                    i++;
                } else {
                    break;
                }
            }
            if (i == start) {
                throw error("期望数字");
            }
            String raw = s.substring(start, i);
            try {
                return Double.valueOf(raw);
            } catch (NumberFormatException ex) {
                throw error("非法数字 " + raw);
            }
        }

        RuntimeException error(String msg) {
            return new IllegalArgumentException("JSON@" + i + ": " + msg);
        }
    }
}
