package dareka.common;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * テキスト文字列を扱うためのユーティリティクラス
 * @since NicoCache_nl+111111mod
 */
public class TextUtil {

    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile(
            "[a-z]{2}\\d{1,9}");
    private static final Pattern THREAD_ID_PATTERN = Pattern.compile(
            "\\d{10,}");
    private static final Pattern BLANK_PATTERN = Pattern.compile(
            "[\\s　]*");
    private static final Pattern STRIP_TAGS_PATTERN = Pattern.compile(
            "<[^>]*>");

    /**
     * 動画ID(=英字2文字＋9桁以下の数字)か？(末尾に"low"が付くものは含まない)
     *
     * @param id 判定する文字列 (nullも可)
     * @return 文字列が動画IDの場合のみ true
     **/
    public static boolean isVideoId(String id) {
        if (id == null) {
            return false;
        }
        int len = id.length();
        if (len < 3 || len > 11) {
            return false;
        }
        char c0 = id.charAt(0);
        char c1 = id.charAt(1);
        if (c0 < 'a' || c0 > 'z' || c1 < 'a' || c1 > 'z') {
            return false;
        }
        for (int i = 2; i < len; i++) {
            char c = id.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * スレッドID(=10桁以上の数字のみ)か？
     *
     * @param id 判定する文字列 (nullも可)
     * @return 文字列がスレッドIDの場合のみ true
     */
    public static boolean isThreadId(String id) {
        if (id == null) {
            return false;
        }
        int len = id.length();
        if (len < 10) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            char c = id.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * 空白のみの文字列か？
     *
     * @param content 判定する文字列 (nullも可)
     * @return 空白のみの文字列 or nullなら true
     */
    public static boolean isBlank(String content) {
        if (content == null) {
            return true;
        }
        int len = content.length();
        for (int i = 0; i < len; i++) {
            char c = content.charAt(i);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\u000B'
                    && c != '\f' && c != '\r' && c != '\u3000') {
                return false;
            }
        }
        return true;
    }

    /**
     * タグを除去する(Prototype.js の同名メソッドと同等)
     *
     * @param content 対象文字列 (nullも可)
     * @return タグを除去した文字列
     */
    public static String stripTags(String content) {
        if (content == null) {
            return null;
        }
        return STRIP_TAGS_PATTERN.matcher(content).replaceAll("");
    }


    private static final Pattern ZERO_WIDTH_CHAR_PATTERN = Pattern.compile(
            "[\\u0323\\u2000-\\u200f\\u2028-\\u202e]");

    /**
     * ゼロ幅文字(ZERO WITH SPACE等)を除去する
     *
     * @param content 対象文字列 (nullも可)
     * @return ゼロ幅文字を削除した文字列
     */
    public static String stripZeroWithChars(String content) {
        if (content == null) {
            return null;
        }
        return ZERO_WIDTH_CHAR_PATTERN.matcher(content).replaceAll("");
    }

    /**
     * HTML の特殊文字をエスケープする(Prototype.js の同名メソッドと同等)<br>
     * 対象となる文字は <b>& < > " '</b> の5種類
     *
     * @param content 対象文字列 (nullも可)
     * @return エスケープした文字列
     * @since NicoCache_nl+120609mod
     */
    public static String escapeHTML(String content) {
        if (content == null) {
            return null;
        }
        int len = content.length();
        int first = -1;
        for (int i = 0; i < len; i++) {
            char c = content.charAt(i);
            if (c == '&' || c == '<' || c == '>' || c == '"' || c == '\'') {
                first = i;
                break;
            }
        }
        if (first < 0) {
            return content;
        }
        StringBuilder sb = new StringBuilder(len + 32);
        sb.append(content, 0, first);
        int last = first;
        for (int i = first; i < len; i++) {
            String esc;
            switch (content.charAt(i)) {
            case '&':  esc = "&amp;";  break;
            case '<':  esc = "&lt;";   break;
            case '>':  esc = "&gt;";   break;
            case '"':  esc = "&quot;"; break;
            case '\'': esc = "&#039;"; break;
            default:   continue;
            }
            if (i > last) {
                sb.append(content, last, i);
            }
            sb.append(esc);
            last = i + 1;
        }
        if (last < len) {
            sb.append(content, last, len);
        }
        return sb.toString();
    }


    private static final Pattern UNESCAPE_PATTERN = Pattern.compile(
            "&([A-Za-z]+|#(\\d+));");
    private static final HashMap<String, Integer> unescapeMap =
            new HashMap<String, Integer>();
    static {
        unescapeMap.put("amp" , 38); // &
        unescapeMap.put("lt"  , 60); // <
        unescapeMap.put("gt"  , 62); // >
        unescapeMap.put("quot", 34); // "
        unescapeMap.put("apos", 39); // '
    }
    private static String i2s(Integer i) {
        return String.valueOf((char)i.intValue());
    }

    /**
     * HTML のエスケープを元に戻す(Prototype.js の同名メソッドと同等)
     *
     * @param content 対象文字列 (nullも可)
     * @return 元に戻した文字列
     * @since NicoCache_nl+120609mod
     */
    public static String unescapeHTML(String content) {
        if (content == null) {
            return null;
        }
        int amp = content.indexOf('&');
        if (amp < 0) {
            return content;
        }
        int len = content.length();
        StringBuilder sb = new StringBuilder(len);
        int last = 0;
        int pos = amp;
        while (pos >= 0) {
            int semi = content.indexOf(';', pos + 1);
            if (semi < 0) {
                break;
            }
            int nextAmp = content.indexOf('&', pos + 1);
            if (nextAmp >= 0 && nextAmp < semi) {
                pos = nextAmp;
                continue;
            }
            int entityStart = pos + 1;
            int entityLen = semi - entityStart;
            int decoded = -1;
            if (entityLen > 0) {
                char first = content.charAt(entityStart);
                if (first == '#') {
                    if (entityLen > 1) {
                        int num = 0;
                        boolean valid = true;
                        for (int k = entityStart + 1; k < semi; k++) {
                            char d = content.charAt(k);
                            if (d < '0' || d > '9') {
                                valid = false;
                                break;
                            }
                            num = num * 10 + (d - '0');
                        }
                        if (valid) {
                            decoded = num;
                        }
                    }
                } else if (entityLen == 2) {
                    if (content.regionMatches(entityStart, "lt", 0, 2)) {
                        decoded = '<';
                    } else if (content.regionMatches(entityStart, "gt", 0, 2)) {
                        decoded = '>';
                    }
                } else if (entityLen == 3) {
                    if (content.regionMatches(entityStart, "amp", 0, 3)) {
                        decoded = '&';
                    }
                } else if (entityLen == 4) {
                    if (content.regionMatches(entityStart, "quot", 0, 4)) {
                        decoded = '"';
                    } else if (content.regionMatches(entityStart, "apos", 0, 4)) {
                        decoded = '\'';
                    }
                }
            }
            if (decoded >= 0) {
                if (pos > last) {
                    sb.append(content, last, pos);
                }
                sb.append((char) decoded);
                last = semi + 1;
                pos = content.indexOf('&', last);
            } else {
                pos = nextAmp;
            }
        }
        if (last == 0) {
            return content;
        }
        if (last < len) {
            sb.append(content, last, len);
        }
        return sb.toString();
    }

    /**
     * 基本的な XML 実体参照(amp,lt,gt,quot,apos)を元の文字に置換する<br>
     * {@linkplain #unescapeHTML(String)} とは異なり、こちらは連続する
     * <b>'&amp;amp;lt;'</b> を <b>'<'</b> と置換する。
     *
     * @param content 対象文字列 (nullも可)
     * @return 置換した文字列
     */
    public static String replaceER(String content) {
        if (content == null || content.indexOf('&') < 0) {
            return content;
        }
        return content.replace("&amp;" , "&" )
                      .replace("&lt;"  , "<" )
                      .replace("&gt;"  , ">" )
                      .replace("&quot;", "\"")
                      .replace("&apos;", "'" );
    }

    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    /**
     * 文字列に対して JSON 準拠のエスケープ処理を行い既存の {@link StringBuilder} へ追記する
     */
    private static void appendEscapedJSON(StringBuilder sb, String content) {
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

    /**
     * 文字列に対して JSON 準拠のエスケープ処理を行う
     * @param content 対象文字列 (nullも可)
     * @return エスケープした文字列
     * @since NicoCache_nl+120609mod
     */
    public static String escapeJSON(String content) {
        if (content == null) {
            return null;
        }
        int len = content.length();
        boolean needsEscape = false;
        for (int i = 0; i < len; i++) {
            char c = content.charAt(i);
            if (c > 127 || c == '/' || c == '"' || c == '\\'
                    || c == '\b' || c == '\f' || c == '\n' || c == '\r' || c == '\t') {
                needsEscape = true;
                break;
            }
        }
        if (!needsEscape) {
            return content;
        }
        StringBuilder sb = new StringBuilder(len + Math.min(len, 64));
        appendEscapedJSON(sb, content);
        return sb.toString();
    }

    private static int hexVal(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    /**
     * JSON のエスケープ文字を元に戻す
     * @param content 対象文字列 (nullも可)
     * @return エスケープ解除した文字列
     * @since NicoCache_nl+120609mod
     */
    public static String unescapeJSON(String content) {
        if (content == null) {
            return null;
        }
        int slash = content.indexOf('\\');
        if (slash < 0) {
            return content;
        }
        int len = content.length();
        StringBuilder sb = new StringBuilder(len);
        int last = 0;
        int i = slash;
        while (i < len) {
            if (content.charAt(i) == '\\' && i + 1 < len) {
                if (i > last) {
                    sb.append(content, last, i);
                }
                char next = content.charAt(i + 1);
                switch (next) {
                case 'b': sb.append('\b'); i += 2; last = i; continue;
                case 'f': sb.append('\f'); i += 2; last = i; continue;
                case 'n': sb.append('\n'); i += 2; last = i; continue;
                case 'r': sb.append('\r'); i += 2; last = i; continue;
                case 't': sb.append('\t'); i += 2; last = i; continue;
                case 'u':
                    if (i + 5 < len) {
                        int h0 = hexVal(content.charAt(i + 2));
                        int h1 = hexVal(content.charAt(i + 3));
                        int h2 = hexVal(content.charAt(i + 4));
                        int h3 = hexVal(content.charAt(i + 5));
                        if (h0 >= 0 && h1 >= 0 && h2 >= 0 && h3 >= 0) {
                            sb.append((char) ((h0 << 12) | (h1 << 8) | (h2 << 4) | h3));
                            i += 6;
                            last = i;
                            continue;
                        }
                    }
                    // Invalid or truncated unicode escape: keep backslash verbatim (matches prior behavior)
                    sb.append('\\');
                    i++;
                    last = i;
                    continue;
                default:
                    sb.append(next);
                    i += 2;
                    last = i;
                    continue;
                }
            }
            int nextSlash = content.indexOf('\\', i + 1);
            if (nextSlash < 0) {
                break;
            }
            i = nextSlash;
        }
        if (last < len) {
            sb.append(content, last, len);
        }
        return sb.toString();
    }


    private static final Pattern ASCII_UTF16_PATTERN = Pattern.compile(
            "(?<!\\\\)(?:\\\\\\\\)*\\\\u([0-9A-Fa-f]{4})");
    private static final Pattern ASCII_ESCAPE_PATTERN = Pattern.compile(
            "(?<!\\\\)(?:\\\\\\\\)*\\\\([/<>'\"])");

    /**
     * \\uXXXX にエスケープされた文字列を UTF-16 に戻す(native2asciiの逆)<br>
     * 更に <b>/ < > ' "</b> のエスケープも元に戻す(JSON仕様に準拠していません)
     *
     * @param content 対象文字列 (nullも可)
     * @return デコードした文字列
     * @see #unescapeJSON(String)
     */
    public static String ascii2native(String content) {
        if (content == null) {
            return null;
        }
        StringBuffer sb = new StringBuffer(content.length());
        Matcher m = ASCII_UTF16_PATTERN.matcher(content);
        while (m.find()) {
            m.appendReplacement(sb, new String(
                    Character.toChars(Integer.parseInt(m.group(1), 16))));
        }
        m.appendTail(sb);
        return ASCII_ESCAPE_PATTERN.matcher(sb.toString()).replaceAll("$1");
    }

    /**
     * 全角の英数字を半角に変換する
     *
     * @param content 変換対象の文字列 (nullも可)
     * @return 変換された文字列
     */
    public static String zen2han(String content) {
        StringBuilder sb = new StringBuilder(content);
        char c;
        for (int i = 0; i < sb.length(); i++) {
            c = sb.charAt(i);
            if ('０' <= c && c <= '９') {
                sb.setCharAt(i, (char) (c - '０' + '0'));
            } else if ('Ａ' <= c && c <= 'Ｚ') {
                sb.setCharAt(i, (char) (c - 'Ａ' + 'A'));
            } else if ('ａ' <= c && c <= 'ｚ') {
                sb.setCharAt(i, (char) (c - 'ａ' + 'a'));
            }
        }
        return sb.toString();
    }

    public static String join(String[] split) {
        return join(split, null, 0);
    }

    public static String join(String[] split, String separator) {
        return join(split, separator, 0);
    }

    public static String join(String[] split, String separator, int limit) {
        return join(Arrays.asList(split), separator, limit);
    }

    public static String join(List<String> split) {
        return join(split, null, 0);
    }

    public static String join(List<String> split, String separator) {
        return join(split, separator, 0);
    }

    /**
     * 分割された文字列を連結する(JavaScript の同名メソッドと同等)
     *
     * @param split 分割された文字列を含むリスト
     * @param separator 区切り文字列、nullを指定した場合はカンマ(",")
     * @param limit 連結する文字列の上限数、デフォルトは全て連結
     * @return 連結された文字列、リストが空の場合は空文字列を返す
     */
    public static String join(List<String> split, String separator, int limit) {
        if (separator == null) {
            separator = ",";
        }
        if (limit == 0 || split.size() < limit) {
            limit = split.size();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < limit; i++) {
            if (split.get(i) != null) {
                if (sb.length() > 0) {
                    sb.append(separator);
                }
                sb.append(split.get(i));
            }
        }
        return sb.toString();
    }

    /**
     * バイト単位の数値を最も適切な単位を付加した文字列に変換する
     *
     * @param bytes バイト単位の数値
     * @return 最も適切な単位を付加した文字列
     */
    public static String bytesToString(long bytes) {
        if (bytes > 1099511627776L) {
            return String.format("%,.3f TB", bytes / 1099511627776.0);
        } else if (bytes > 1073741824L) {
            return String.format("%,.2f GB", bytes / 1073741824.0);
        } else if (bytes > 1048576L) {
            return String.format("%,.1f MB", bytes / 1048576.0);
        } else if (bytes > 1024L) {
            return String.format("%,.1f KB", bytes / 1024.0);
        } else if (bytes > 1L) {
            return bytes + " bytes";
        }
        return bytes + " byte";
    }

}
