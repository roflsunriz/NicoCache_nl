package functional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import dareka.internal.ProxyAuthenticator;
import dareka.processor.HttpRequestHeader;
import dareka.processor.StringResource;

/**
 * {@link ProxyAuthenticator} と 407 応答を検証する。
 */
public final class ProxyAuthenticatorUnitTest {
    private ProxyAuthenticatorUnitTest() {
    }

    public static void run() throws Exception {
        testCredentialVerification();
        testSystemPropertyAndResponse();
    }

    private static void testCredentialVerification() {
        assertTrue(ProxyAuthenticator.isAuthorized(null, "", ""),
                "empty expectedUser disables authentication");
        assertTrue(!ProxyAuthenticator.isAuthorized(null, "alice", "secret"),
                "missing header must be rejected");
        assertTrue(!ProxyAuthenticator.isAuthorized("Bearer abc", "alice", "secret"),
                "non-Basic scheme must be rejected");
        assertTrue(!ProxyAuthenticator.isAuthorized("Basic !!!", "alice", "secret"),
                "invalid base64 must be rejected");

        String noColon = Base64.getEncoder().encodeToString("alice".getBytes(StandardCharsets.UTF_8));
        assertTrue(!ProxyAuthenticator.isAuthorized("Basic " + noColon, "alice", "secret"),
                "credentials without colon must be rejected");

        String valid = Base64.getEncoder().encodeToString(
                "alice:sec:ret".getBytes(StandardCharsets.UTF_8));
        assertTrue(ProxyAuthenticator.isAuthorized("Basic " + valid, "alice", "sec:ret"),
                "valid credentials including colon in password must pass");
        assertTrue(ProxyAuthenticator.isAuthorized("basic " + valid, "alice", "sec:ret"),
                "case-insensitive Basic prefix must pass");
        assertTrue(!ProxyAuthenticator.isAuthorized("Basic " + valid, "alice", "wrong"),
                "wrong password must be rejected");
        assertTrue(!ProxyAuthenticator.isAuthorized("Basic " + valid, "bob", "sec:ret"),
                "wrong user must be rejected");
    }

    private static void testSystemPropertyAndResponse() throws Exception {
        String prevUser = System.getProperty("proxyAuthUser");
        String prevPass = System.getProperty("proxyAuthPassword");
        try {
            System.setProperty("proxyAuthUser", "nico");
            System.setProperty("proxyAuthPassword", "pass123");

            byte[] unauthReq = ("GET http://example.com/ HTTP/1.1\r\n"
                    + "Host: example.com\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
            HttpRequestHeader unauthHeader = new HttpRequestHeader(
                    new ByteArrayInputStream(unauthReq), false);
            assertTrue(ProxyAuthenticator.isEnabled(), "auth must be enabled");
            assertTrue(!ProxyAuthenticator.isAuthorized(unauthHeader),
                    "request without Proxy-Authorization must fail");

            String token = Base64.getEncoder().encodeToString(
                    "nico:pass123".getBytes(StandardCharsets.UTF_8));
            byte[] authReq = ("GET http://example.com/ HTTP/1.1\r\n"
                    + "Host: example.com\r\n"
                    + ProxyAuthenticator.PROXY_AUTHORIZATION + ": Basic " + token + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII);
            HttpRequestHeader authHeader = new HttpRequestHeader(
                    new ByteArrayInputStream(authReq), false);
            assertTrue(ProxyAuthenticator.isAuthorized(authHeader),
                    "request with valid Proxy-Authorization must pass");

            StringResource resource = ProxyAuthenticator.createAuthRequiredResource("NicoCache_nl");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Socket socket = new Socket() {
                @Override
                public OutputStream getOutputStream() {
                    return out;
                }
            };
            resource.transferTo(socket, unauthHeader, null);
            String response = out.toString(StandardCharsets.UTF_8);
            assertTrue(response.startsWith("HTTP/1.1 407 Proxy Authentication Required"),
                    "407 status line expected: " + response);
            assertTrue(response.contains("Proxy-Authenticate: Basic realm=\"NicoCache_nl\""),
                    "Proxy-Authenticate header expected: " + response);
        } finally {
            restoreProperty("proxyAuthUser", prevUser);
            restoreProperty("proxyAuthPassword", prevPass);
        }
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
