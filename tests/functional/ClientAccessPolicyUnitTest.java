package functional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import dareka.internal.ClientAccessPolicy;
import dareka.processor.HttpRequestHeader;
import dareka.processor.Resource;
import dareka.processor.impl.NicoCacheWebProcessor;

/**
 * {@link ClientAccessPolicy} と {@link NicoCacheWebProcessor} の接続元アドレス制御を検証する。
 */
public final class ClientAccessPolicyUnitTest {
    private ClientAccessPolicyUnitTest() {
    }

    public static void run() throws Exception {
        testAddressMatching();
        testCidrAndMultiplePolicies();
        testNicoCacheWebProcessorAllowFrom();
    }

    private static void testAddressMatching() throws Exception {
        InetAddress loopbackV4 = InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 });
        InetAddress loopbackV6 = InetAddress.getByName("::1");
        InetAddress lanC = InetAddress.getByAddress(new byte[] { (byte) 192, (byte) 168, 1, 20 });
        InetAddress lanBMin = InetAddress.getByAddress(new byte[] { (byte) 172, 16, 0, 1 });
        InetAddress lanBMax = InetAddress.getByAddress(new byte[] { (byte) 172, 31, (byte) 255, 1 });
        InetAddress lanBOut = InetAddress.getByAddress(new byte[] { (byte) 172, 32, 0, 1 });
        InetAddress lanA = InetAddress.getByAddress(new byte[] { 10, 0, 0, 5 });
        InetAddress publicIp = InetAddress.getByAddress(new byte[] { 8, 8, 8, 8 });

        assertTrue(!ClientAccessPolicy.isAllowed((InetAddress) null, "all"),
                "null address must be rejected");
        assertTrue(!ClientAccessPolicy.isAllowed((Socket) null),
                "null socket must be rejected");

        for (String mode : new String[] { "local", "lan", "lanC", "lanB", "lanA", "all", "invalid", null }) {
            assertTrue(ClientAccessPolicy.isAllowed(loopbackV4, mode),
                    "IPv4 loopback must be allowed in mode=" + mode);
            assertTrue(ClientAccessPolicy.isAllowed(loopbackV6, mode),
                    "IPv6 loopback must be allowed in mode=" + mode);
        }

        assertTrue(!ClientAccessPolicy.isAllowed(lanC, "local"), "lanC rejected in local");
        assertTrue(ClientAccessPolicy.isAllowed(lanC, "lan"), "lanC allowed in lan");
        assertTrue(ClientAccessPolicy.isAllowed(lanC, "lanC"), "lanC allowed in lanC");
        assertTrue(!ClientAccessPolicy.isAllowed(lanC, "lanB"), "lanC rejected in lanB");
        assertTrue(!ClientAccessPolicy.isAllowed(lanC, "lanA"), "lanC rejected in lanA");
        assertTrue(ClientAccessPolicy.isAllowed(lanC, "all"), "lanC allowed in all");

        assertTrue(ClientAccessPolicy.isAllowed(lanBMin, "lanB"), "172.16.0.1 allowed in lanB");
        assertTrue(ClientAccessPolicy.isAllowed(lanBMax, "lanB"), "172.31.255.1 allowed in lanB");
        assertTrue(!ClientAccessPolicy.isAllowed(lanBOut, "lanB"), "172.32.0.1 rejected in lanB");

        assertTrue(ClientAccessPolicy.isAllowed(lanA, "lanA"), "10.0.0.5 allowed in lanA");
        assertTrue(!ClientAccessPolicy.isAllowed(lanA, "lanC"), "10.0.0.5 rejected in lanC");

        assertTrue(!ClientAccessPolicy.isAllowed(publicIp, "local"), "public IP rejected in local");
        assertTrue(!ClientAccessPolicy.isAllowed(publicIp, "lanC"), "public IP rejected in lanC");
        assertTrue(!ClientAccessPolicy.isAllowed(publicIp, "lanB"), "public IP rejected in lanB");
        assertTrue(!ClientAccessPolicy.isAllowed(publicIp, "lanA"), "public IP rejected in lanA");
        assertTrue(ClientAccessPolicy.isAllowed(publicIp, "all"), "public IP allowed in all");
    }

    private static void testCidrAndMultiplePolicies() throws Exception {
        InetAddress vpnClient = InetAddress.getByAddress(new byte[] { 100, 64, 12, 34 });
        InetAddress vpnOut = InetAddress.getByAddress(new byte[] { 100, (byte) 128, 0, 1 });
        InetAddress singleIp = InetAddress.getByAddress(new byte[] { (byte) 203, 0, 113, 42 });
        InetAddress ipv6Ula = InetAddress.getByName("fd12:3456:789a::1");
        InetAddress ipv6Out = InetAddress.getByName("2001:db8::1");

        assertTrue(ClientAccessPolicy.isAllowed(vpnClient, "100.64.0.0/10"),
                "CGNAT IP must match 100.64.0.0/10");
        assertTrue(!ClientAccessPolicy.isAllowed(vpnOut, "100.64.0.0/10"),
                "100.128.0.1 must not match 100.64.0.0/10");
        assertTrue(ClientAccessPolicy.isAllowed(singleIp, "192.168.1.0/24, 203.0.113.42"),
                "comma-separated IP list must allow exact IP");
        assertTrue(!ClientAccessPolicy.isAllowed(vpnOut, "192.168.1.0/24, 203.0.113.42"),
                "unrelated IP must be rejected in comma-separated list");
        assertTrue(ClientAccessPolicy.isAllowed(ipv6Ula, "fd00::/8"),
                "IPv6 ULA must match fd00::/8");
        assertTrue(!ClientAccessPolicy.isAllowed(ipv6Out, "fd00::/8"),
                "2001:db8::1 must not match fd00::/8");

        assertTrue(ClientAccessPolicy.isValidPolicy("local"), "local is valid");
        assertTrue(ClientAccessPolicy.isValidPolicy("lan, 100.64.0.0/10, fd00::/8"),
                "mixed policy is valid");
        assertTrue(!ClientAccessPolicy.isValidPolicy(""), "empty policy is invalid");
        assertTrue(!ClientAccessPolicy.isValidPolicy("192.168.1.0/33"),
                "out-of-range IPv4 prefix is invalid");
        assertTrue(!ClientAccessPolicy.isValidPolicy("example.com"),
                "hostname is invalid");
        assertTrue(ClientAccessPolicy.isLocalOnly("local"), "local is local-only");
        assertTrue(!ClientAccessPolicy.isLocalOnly("192.168.1.0/24"),
                "CIDR is not local-only");
    }

    private static void testNicoCacheWebProcessorAllowFrom() throws Exception {
        String previous = System.getProperty("allowFrom");
        NicoCacheWebProcessor processor = new NicoCacheWebProcessor();
        InetAddress lanClient = InetAddress.getByAddress(new byte[] { (byte) 192, (byte) 168, 10, 55 });
        InetAddress publicClient = InetAddress.getByAddress(new byte[] { (byte) 203, 0, 113, 5 });
        try {
            System.setProperty("allowFrom", "local");
            String localDenied = invokeHealthLive(processor, lanClient);
            assertTrue(localDenied.startsWith("HTTP/1.1 403 Forbidden"),
                    "allowFrom=local must reject LAN client: " + localDenied);
            assertTrue(localDenied.contains("\"code\":\"forbidden_address\""),
                    "expected forbidden_address error code: " + localDenied);

            System.setProperty("allowFrom", "lanC");
            String lanAllowed = invokeHealthLive(processor, lanClient);
            assertTrue(lanAllowed.startsWith("HTTP/1.1 200 OK"),
                    "allowFrom=lanC must allow 192.168.x.x client: " + lanAllowed);
            assertTrue(lanAllowed.contains("{\"status\":\"ok\"}"),
                    "expected health live JSON body: " + lanAllowed);

            String publicDeniedInLan = invokeHealthLive(processor, publicClient);
            assertTrue(publicDeniedInLan.startsWith("HTTP/1.1 403 Forbidden"),
                    "allowFrom=lanC must reject non-LAN client: " + publicDeniedInLan);

            System.setProperty("allowFrom", "all");
            String publicAllowedInAll = invokeHealthLive(processor, publicClient);
            assertTrue(publicAllowedInAll.startsWith("HTTP/1.1 200 OK"),
                    "allowFrom=all must allow any client: " + publicAllowedInAll);
        } finally {
            if (previous == null) {
                System.clearProperty("allowFrom");
            } else {
                System.setProperty("allowFrom", previous);
            }
        }
    }

    private static String invokeHealthLive(NicoCacheWebProcessor processor, InetAddress clientAddr)
            throws IOException {
        byte[] rawRequest = ("GET https://nicocachenl.test/api/v1/health/live HTTP/1.1\r\n"
                + "Host: nicocachenl.test\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        HttpRequestHeader request = new HttpRequestHeader(
                new ByteArrayInputStream(rawRequest), false);
        StubSocket socket = new StubSocket(clientAddr);
        Resource resource = processor.onRequest(request, socket);
        if (resource == null) {
            throw new AssertionError("NicoCacheWebProcessor returned null");
        }
        resource.transferTo(socket, request, null);
        return socket.writtenUtf8();
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class StubSocket extends Socket {
        private final InetAddress address;
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();

        StubSocket(InetAddress address) {
            this.address = address;
        }

        @Override
        public InetAddress getInetAddress() {
            return address;
        }

        @Override
        public OutputStream getOutputStream() {
            return output;
        }

        String writtenUtf8() {
            return output.toString(StandardCharsets.UTF_8);
        }
    }
}
