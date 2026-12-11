package nicocache.diagnostics;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.Properties;
import java.util.stream.Stream;

public final class HeartbeatEvaluatorTest {
    private HeartbeatEvaluatorTest() { }

    public static void main(String[] args) throws Exception {
        HeartbeatEvaluator evaluator = new HeartbeatEvaluator(3);
        assertFalse(evaluator.accept(stopped(), false).incident,
                "initial stopped state is not an incident");
        assertFalse(evaluator.accept(healthy(101L), false).incident,
                "healthy session starts monitoring");
        assertFalse(evaluator.accept(proxyFailure(101L), false).incident,
                "first miss is debounced");
        assertFalse(evaluator.accept(proxyFailure(101L), false).incident,
                "second miss is debounced");
        HeartbeatEvaluator.Decision failure = evaluator.accept(
                proxyFailure(101L), false);
        assertTrue(failure.incident, "third miss creates an incident");
        assertEquals("proxy-heartbeat-lost", failure.reason,
                "proxy failure reason");
        assertFalse(evaluator.accept(proxyFailure(101L), false).incident,
                "one incident is generated per failure episode");
        evaluator.accept(healthy(101L), false);
        evaluator.accept(healthy(101L), false);
        evaluator.accept(healthy(101L), false);
        evaluator.accept(controlFailure(101L), false);
        evaluator.accept(controlFailure(101L), false);
        assertTrue(evaluator.accept(controlFailure(101L), false).incident,
                "recovered session can generate a later incident");

        HeartbeatEvaluator planned = new HeartbeatEvaluator(3);
        planned.accept(healthy(202L), false);
        assertFalse(planned.accept(proxyFailure(202L), true).incident,
                "planned stop suppresses heartbeat loss while exiting");
        assertFalse(planned.accept(proxyFailure(202L), true).incident,
                "planned slow shutdown remains suppressed");
        assertFalse(planned.accept(proxyFailure(202L), true).incident,
                "planned stop cannot cross the failure threshold");
        assertFalse(planned.accept(stopped(), true).incident,
                "planned stop must not generate a report");

        HeartbeatEvaluator crash = new HeartbeatEvaluator(3);
        crash.accept(healthy(303L), false);
        HeartbeatEvaluator.Decision exit = crash.accept(stopped(), false);
        assertTrue(exit.incident, "unexpected exit creates an incident");
        assertEquals("process-exited", exit.reason, "exit reason");
        testCoreProbeStartingWithoutProxy();
        System.out.println("Heartbeat evaluator tests passed");
    }

    private static void testCoreProbeStartingWithoutProxy() throws Exception {
        Path root = Files.createTempDirectory("nicocache-core-probe-test-");
        try {
            Path app = Files.createDirectories(root.resolve("app"));
            Path data = Files.createDirectories(root.resolve("data"));
            DiagnosticsPaths paths = DiagnosticsPaths.resolve(app, data);
            int closedProxyPort;
            try (ServerSocket unused = new ServerSocket(0)) {
                closedProxyPort = unused.getLocalPort();
            }
            try (ServerSocket control = new ServerSocket()) {
                control.bind(new InetSocketAddress("127.0.0.1", 0));
                Files.createDirectories(paths.controlStatus().getParent());
                Properties props = new Properties();
                props.setProperty("host", "127.0.0.1");
                props.setProperty("port", Integer.toString(control.getLocalPort()));
                props.setProperty("proxyPort", Integer.toString(closedProxyPort));
                props.setProperty("token", "probe-token");
                props.setProperty("pid",
                        Long.toString(ProcessHandle.current().pid()));
                props.setProperty("state", "starting");
                props.setProperty("phase", "cache-scan");
                try (OutputStream out = Files.newOutputStream(paths.controlStatus())) {
                    props.store(out, "starting state");
                }
                Thread responder = new Thread(() -> {
                    try (Socket client = control.accept()) {
                        BufferedReader reader = new BufferedReader(
                                new InputStreamReader(client.getInputStream(),
                                        StandardCharsets.US_ASCII));
                        String line;
                        while ((line = reader.readLine()) != null
                                && !line.isEmpty()) {
                            // drain headers
                        }
                        byte[] body = "{\"status\":\"ok\"}"
                                .getBytes(StandardCharsets.UTF_8);
                        String headers = "HTTP/1.1 200 OK\r\n"
                                + "Content-Type: application/json\r\n"
                                + "Content-Length: " + body.length + "\r\n"
                                + "Connection: close\r\n\r\n";
                        OutputStream out = client.getOutputStream();
                        out.write(headers.getBytes(StandardCharsets.US_ASCII));
                        out.write(body);
                        out.flush();
                    } catch (IOException ignored) {
                    }
                });
                responder.setDaemon(true);
                responder.start();

                CoreProbe probe = new CoreProbe(paths);
                HeartbeatSample sample = probe.probe();
                assertEquals(HeartbeatSample.Health.STARTING, sample.health,
                        "starting core with reachable control API must not be flagged as proxy failure");
                assertTrue(sample.controlAlive, "control API must be reachable");
                assertFalse(sample.proxyAlive, "proxy is not yet listening");
            }
        } finally {
            try (Stream<Path> walk = Files.walk(root)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                    }
                });
            }
        }
    }

    private static HeartbeatSample healthy(long pid) {
        return sample(pid, true, true, true, HeartbeatSample.Health.HEALTHY);
    }
    private static HeartbeatSample proxyFailure(long pid) {
        return sample(pid, true, true, false,
                HeartbeatSample.Health.PROXY_UNRESPONSIVE);
    }
    private static HeartbeatSample controlFailure(long pid) {
        return sample(pid, true, false, true,
                HeartbeatSample.Health.CONTROL_UNRESPONSIVE);
    }
    private static HeartbeatSample stopped() {
        return sample(-1L, false, false, false, HeartbeatSample.Health.STOPPED);
    }
    private static HeartbeatSample sample(long pid, boolean process,
            boolean control, boolean proxy, HeartbeatSample.Health health) {
        return new HeartbeatSample(Instant.now(), pid,
                process ? "running" : "stopped", process, control, proxy,
                1L, 1L, "", health);
    }
    private static void assertTrue(boolean value, String message) {
        if (!value) { throw new AssertionError(message); }
    }
    private static void assertFalse(boolean value, String message) {
        if (value) { throw new AssertionError(message); }
    }
    private static void assertEquals(Object expected, Object actual,
            String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected
                    + ", actual=" + actual);
        }
    }
}
