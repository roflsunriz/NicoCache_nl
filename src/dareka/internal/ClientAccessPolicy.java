package dareka.internal;

import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;

/**
 * `allowFrom` 設定に基づいてクライアントの接続元 IP アドレスを判定する内部ポリシー。
 */
public final class ClientAccessPolicy {
    private ClientAccessPolicy() {
    }

    /**
     * 指定されたソケットが現在の {@code allowFrom} システムプロパティで許可されているか判定する。
     */
    public static boolean isAllowed(Socket socket) {
        return socket != null && isAllowed(socket.getInetAddress());
    }

    /**
     * 指定されたアドレスが現在の {@code allowFrom} システムプロパティで許可されているか判定する。
     */
    public static boolean isAllowed(InetAddress address) {
        return isAllowed(address, System.getProperty("allowFrom", "local"));
    }

    /**
     * 指定されたアドレスが {@code allowFrom} 設定値で許可されているか判定する。
     */
    public static boolean isAllowed(InetAddress address, String allowFrom) {
        if (address == null) {
            return false;
        }
        if (address.isLoopbackAddress()) {
            return true;
        }
        if (allowFrom == null) {
            return false;
        }
        byte[] ip = address.getAddress();
        if (ip == null) {
            return false;
        }
        return isAllowedAddressBytes(ip, allowFrom);
    }

    private static final class CachedTokens {
        final String allowFrom;
        final String[] tokens;

        CachedTokens(String allowFrom, String[] tokens) {
            this.allowFrom = allowFrom;
            this.tokens = tokens;
        }
    }

    private static volatile CachedTokens cachedTokens;

    private static String[] parseTokens(String allowFrom) {
        CachedTokens cached = cachedTokens;
        if (cached != null && allowFrom.equals(cached.allowFrom)) {
            return cached.tokens;
        }
        String[] raw = allowFrom.split(",");
        java.util.ArrayList<String> list = new java.util.ArrayList<>(raw.length);
        for (String r : raw) {
            String t = r.trim();
            if (!t.isEmpty()) {
                list.add(t);
            }
        }
        String[] result = list.toArray(new String[0]);
        cachedTokens = new CachedTokens(allowFrom, result);
        return result;
    }

    /**
     * 非ループバックの IP バイト列が {@code allowFrom} 設定値で許可されているか判定する。
     */
    public static boolean isAllowedAddressBytes(byte[] ip, String allowFrom) {
        if (ip == null || allowFrom == null) {
            return false;
        }
        for (String token : parseTokens(allowFrom)) {
            if (matchesToken(ip, token)) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code allowFrom} の設定文字列が構文上有効か判定する。
     */
    public static boolean isValidPolicy(String allowFrom) {
        if (allowFrom == null || allowFrom.trim().isEmpty()) {
            return false;
        }
        boolean hasToken = false;
        for (String rawToken : allowFrom.split(",")) {
            String token = rawToken.trim();
            if (token.isEmpty()) {
                continue;
            }
            hasToken = true;
            if (!isValidToken(token)) {
                return false;
            }
        }
        return hasToken;
    }

    /**
     * {@code allowFrom} がローカルループバックのみを許可する設定か判定する。
     */
    public static boolean isLocalOnly(String allowFrom) {
        if (allowFrom == null || allowFrom.trim().isEmpty()) {
            return true;
        }
        boolean hasToken = false;
        for (String rawToken : allowFrom.split(",")) {
            String token = rawToken.trim();
            if (token.isEmpty()) {
                continue;
            }
            hasToken = true;
            if (!"local".equals(token)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesToken(byte[] ip, String token) {
        switch (token) {
        case "all":
            return true;
        case "lan":
        case "lanC":
            return ip.length == 4 && ip[0] == (byte) 192 && ip[1] == (byte) 168;
        case "lanB":
            return ip.length == 4 && ip[0] == (byte) 172 && 16 <= ip[1] && ip[1] < 32;
        case "lanA":
            return ip.length == 4 && ip[0] == 10;
        case "local":
            return false;
        default:
            CidrRule rule = parseCidrRule(token);
            return rule != null && rule.matches(ip);
        }
    }

    private static boolean isValidToken(String token) {
        switch (token) {
        case "all":
        case "lan":
        case "lanC":
        case "lanB":
        case "lanA":
        case "local":
            return true;
        default:
            return parseCidrRule(token) != null;
        }
    }

    private static CidrRule parseCidrRule(String token) {
        int slash = token.indexOf('/');
        String addressPart = slash >= 0 ? token.substring(0, slash).trim() : token;
        byte[] networkBytes = parseNumericIp(addressPart);
        if (networkBytes == null) {
            return null;
        }
        int maxBits = networkBytes.length * 8;
        int prefixLength = maxBits;
        if (slash >= 0) {
            String prefixPart = token.substring(slash + 1).trim();
            if (prefixPart.isEmpty()) {
                return null;
            }
            try {
                prefixLength = Integer.parseInt(prefixPart);
            } catch (NumberFormatException e) {
                return null;
            }
            if (prefixLength < 0 || prefixLength > maxBits) {
                return null;
            }
        }
        return new CidrRule(networkBytes, prefixLength);
    }

    private static byte[] parseNumericIp(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (text.indexOf(':') >= 0) {
            if (!isNumericIpv6Literal(text)) {
                return null;
            }
            try {
                byte[] bytes = InetAddress.getByName(text).getAddress();
                return bytes != null && (bytes.length == 4 || bytes.length == 16)
                        ? bytes : null;
            } catch (UnknownHostException e) {
                return null;
            }
        }
        return parseIpv4Bytes(text);
    }

    private static boolean isNumericIpv6Literal(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean hex = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!hex && c != ':' && c != '.') {
                return false;
            }
        }
        return true;
    }

    private static byte[] parseIpv4Bytes(String text) {
        String[] parts = text.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return null;
            }
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (c < '0' || c > '9') {
                    return null;
                }
            }
            int value;
            try {
                value = Integer.parseInt(part);
            } catch (NumberFormatException e) {
                return null;
            }
            if (value < 0 || value > 255) {
                return null;
            }
            bytes[i] = (byte) value;
        }
        return bytes;
    }

    private static final class CidrRule {
        private final byte[] network;
        private final int prefixLength;

        private CidrRule(byte[] network, int prefixLength) {
            this.network = network;
            this.prefixLength = prefixLength;
        }

        private boolean matches(byte[] ip) {
            if (ip == null || ip.length != network.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (ip[i] != network[i]) {
                    return false;
                }
            }
            int remainingBits = prefixLength % 8;
            if (remainingBits == 0) {
                return true;
            }
            int mask = 0xFF << (8 - remainingBits);
            return (ip[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }
}
