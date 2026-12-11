package dareka.common.json;

import dareka.common.TextUtil;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Collections;

public class JsonObject extends JsonValue {
    Map<String, JsonValue> members = new LinkedHashMap<>();

    @Override
    public String toString() {
        return "{object}";
    }

    @Override
    public StringBuilder toJson(StringBuilder sb) {
        boolean needComma = false;
        sb.append('{');
        for (Map.Entry<String, JsonValue> e : members.entrySet()) {
            if (needComma) {
                sb.append(',');
            } else {
                needComma = true;
            }
            sb.append('"');
            appendEscapedKey(sb, e.getKey());
            sb.append('"');
            sb.append(':');
            e.getValue().toJson(sb);
        }
        return sb.append('}');
    }

    @Override
    public boolean toBoolean() {
        return true;
    }

    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    private static void appendEscapedKey(StringBuilder sb, String content) {
        if (content == null) {
            return;
        }
        int len = content.length();
        int last = 0;
        for (int i = 0; i < len; i++) {
            char c = content.charAt(i);
            if (c > 127) {
                if (i > last) {
                    sb.append(content, last, i);
                }
                sb.append("\\u")
                  .append(HEX_DIGITS[(c >>> 12) & 0xF])
                  .append(HEX_DIGITS[(c >>> 8) & 0xF])
                  .append(HEX_DIGITS[(c >>> 4) & 0xF])
                  .append(HEX_DIGITS[c & 0xF]);
                last = i + 1;
            } else {
                String esc;
                switch (c) {
                case '/' : esc = "\\/";  break;
                case '"' : esc = "\\\""; break;
                case '\\': esc = "\\\\"; break;
                case '\b': esc = "\\b";  break;
                case '\f': esc = "\\f";  break;
                case '\n': esc = "\\n";  break;
                case '\r': esc = "\\r";  break;
                case '\t': esc = "\\t";  break;
                default  : continue;
                }
                if (i > last) {
                    sb.append(content, last, i);
                }
                sb.append(esc);
                last = i + 1;
            }
        }
        if (last < len) {
            sb.append(content, last, len);
        }
    }

    public JsonValue get(String key) {
        JsonValue v = members.get(key);
        return v != null ? v : Json.NULL_SINGLETON;
    }

    public JsonObject put(String key, JsonValue value) {
        members.put(key, value);
        return this;
    }

    public Map<String, JsonValue> getMap() {
        return Collections.unmodifiableMap(members);
    }
}
