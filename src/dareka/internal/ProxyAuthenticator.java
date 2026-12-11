package dareka.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

import dareka.processor.HttpRequestHeader;
import dareka.processor.StringResource;

/**
 * プロキシーの Basic 認証（{@code Proxy-Authorization}）を検証する内部ヘルパー。
 */
public final class ProxyAuthenticator {
    public static final String PROXY_AUTHENTICATE = "Proxy-Authenticate";
    public static final String PROXY_AUTHORIZATION = "Proxy-Authorization";
    private static final String BASIC_PREFIX = "Basic ";

    private ProxyAuthenticator() {
    }

    /**
     * 現在の設定でプロキシー認証が有効かどうかを返す。
     */
    public static boolean isEnabled() {
        String user = System.getProperty("proxyAuthUser", "");
        return !user.isEmpty();
    }

    /**
     * リクエストヘッダーが現在の {@code proxyAuthUser}/{@code proxyAuthPassword} で認証されているか判定する。
     */
    public static boolean isAuthorized(HttpRequestHeader requestHeader) {
        if (!isEnabled()) {
            return true;
        }
        if (requestHeader == null) {
            return false;
        }
        String headerValue = requestHeader.getMessageHeader(PROXY_AUTHORIZATION);
        String expectedUser = System.getProperty("proxyAuthUser", "");
        String expectedPassword = System.getProperty("proxyAuthPassword", "");
        return isAuthorized(headerValue, expectedUser, expectedPassword);
    }

    /**
     * 407 Proxy Authentication Required 応答リソースを生成する。
     */
    public static StringResource createAuthRequiredResource(String realm) {
        String safeRealm = realm == null || realm.isEmpty() ? "NicoCache_nl" : realm;
        return new StringResource(
                "HTTP/1.1 407 Proxy Authentication Required\r\n"
                        + PROXY_AUTHENTICATE + ": Basic realm=\"" + safeRealm + "\"",
                "407 Proxy Authentication Required") {
        };
    }

    /**
     * {@code Proxy-Authorization} ヘッダー値を指定のユーザー名・パスワードと照合する。
     */
    public static boolean isAuthorized(String headerValue, String expectedUser,
            String expectedPassword) {
        if (expectedUser == null || expectedUser.isEmpty()) {
            return true;
        }
        if (headerValue == null) {
            return false;
        }
        String trimmed = headerValue.trim();
        if (trimmed.length() <= BASIC_PREFIX.length()
                || !trimmed.regionMatches(true, 0, BASIC_PREFIX, 0, BASIC_PREFIX.length())) {
            return false;
        }
        String encoded = trimmed.substring(BASIC_PREFIX.length()).trim();
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            return false;
        }
        String credentials = new String(decoded, StandardCharsets.UTF_8);
        int separator = credentials.indexOf(':');
        if (separator < 0) {
            return false;
        }
        String actualUser = credentials.substring(0, separator);
        String actualPassword = credentials.substring(separator + 1);
        String safeExpectedPassword = expectedPassword == null ? "" : expectedPassword;
        return MessageDigest.isEqual(
                actualUser.getBytes(StandardCharsets.UTF_8),
                expectedUser.getBytes(StandardCharsets.UTF_8))
                && MessageDigest.isEqual(
                        actualPassword.getBytes(StandardCharsets.UTF_8),
                        safeExpectedPassword.getBytes(StandardCharsets.UTF_8));
    }
}
