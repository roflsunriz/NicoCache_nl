package nicocache.launcher;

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
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/** Regression tests for GUI and headless core launch modes. */
public final class CoreProcessTest {
    private CoreProcessTest() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("nicocache-core-process-test-");
        try {
            Path application = root.resolve("application");
            Path data = root.resolve("data");
            Files.createDirectories(application);
            Files.createDirectories(data);
            Files.createFile(application.resolve("NicoCache_nl.jar"));
            Path jreBin = application.resolve("jre/bin");
            Files.createDirectories(jreBin);
            Files.createFile(jreBin.resolve(
                    System.getProperty("os.name", "").toLowerCase()
                            .contains("win") ? "java.exe" : "java"));

            LauncherPaths paths = LauncherPaths.resolve(application, data);
            CoreProcess core = new CoreProcess(paths);
            List<String> guiCommand = core.buildStartCommand(false);
            assertTrue(guiCommand.get(0).startsWith(jreBin.toString()),
                    "core must use the bundled JRE");
            assertFalse(guiCommand.contains("--headless"),
                    "GUI launch must not disable the core GUI");
            assertTrue(guiCommand.contains(
                            "--enable-native-access=ALL-UNNAMED"),
                    "zstd-jni native access must be explicitly enabled");
            assertFalse(guiCommand.stream().anyMatch(
                            argument -> argument.startsWith("-Xmx")),
                    "launcher must not cap the core heap below the JDK default");
            assertEquals(java.time.Duration.ofMinutes(5),
                    CoreProcess.START_TIMEOUT,
                    "slow cache storage must have enough startup time");

            List<String> headlessCommand = core.buildStartCommand(true);
            assertTrue(headlessCommand.contains("--headless"),
                    "headless launch must disable the core GUI");
            assertEquals(1, count(headlessCommand, "--headless"),
                    "headless flag must be passed exactly once");
            assertEquals(paths.getCoreJar().toString(),
                    headlessCommand.get(headlessCommand.indexOf("-jar") + 1),
                    "core JAR must be launched in both modes");

            Files.delete(jreBin.resolve(
                    System.getProperty("os.name", "").toLowerCase()
                            .contains("win") ? "java.exe" : "java"));
            assertTrue(core.buildStartCommand(false).get(0).startsWith(
                            Path.of(System.getProperty("java.home"), "bin")
                                    .toString()),
                    "development checkout must fall back to the current JRE");
            testWaitUntilReadyExtendsWhileProgressing(application, data);
            testWaitUntilReadyTimesOutWhenStalled(application, data);
            System.out.println("Core process mode tests passed");
        } finally {
            deleteTree(root);
        }
    }

    private static void testWaitUntilReadyExtendsWhileProgressing(
            Path application, Path data) throws Exception {
        LauncherPaths paths = LauncherPaths.resolve(application, data);
        AtomicInteger calls = new AtomicInteger(0);
        try (ServerSocket server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            writeControlStatus(paths.getControlStatusFile(),
                    server.getLocalPort(), "test-token", "starting",
                    "cache-scan");
            Thread responder = new Thread(() -> {
                try {
                    while (!server.isClosed()) {
                        try (Socket client = server.accept()) {
                            readHttpHeaders(client);
                            int n = calls.incrementAndGet();
                            String body;
                            if (n < 6) {
                                Thread.sleep(120L);
                                body = "{\"status\":\"starting\",\"phase\":\"cache-scan\","
                                        + "\"scannedEntries\":" + (n * 100)
                                        + ",\"progressSequence\":" + n + "}";
                            } else {
                                writeControlStatus(paths.getControlStatusFile(),
                                        server.getLocalPort(), "test-token",
                                        "running", "ready");
                                body = "{\"status\":\"running\",\"phase\":\"ready\","
                                        + "\"scannedEntries\":600,\"progressSequence\":6}";
                            }
                            writeHttpJson(client, body);
                        }
                    }
                } catch (Exception ignored) {
                }
            });
            responder.setDaemon(true);
            responder.start();

            // Total wait (~600ms+) exceeds the 350ms idle timeout, but progress advances.
            ControlClient.waitUntilReady(paths, null, Duration.ofMillis(350));
            assertTrue(calls.get() >= 6,
                    "waitUntilReady must keep waiting while progressSequence advances");
        } finally {
            Files.deleteIfExists(paths.getControlStatusFile());
        }
    }

    private static void testWaitUntilReadyTimesOutWhenStalled(
            Path application, Path data) throws Exception {
        LauncherPaths paths = LauncherPaths.resolve(application, data);
        try (ServerSocket server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            writeControlStatus(paths.getControlStatusFile(),
                    server.getLocalPort(), "test-token", "starting",
                    "cache-scan");
            Thread responder = new Thread(() -> {
                try {
                    while (!server.isClosed()) {
                        try (Socket client = server.accept()) {
                            readHttpHeaders(client);
                            writeHttpJson(client,
                                    "{\"status\":\"starting\",\"phase\":\"cache-scan\","
                                            + "\"scannedEntries\":10,\"progressSequence\":1}");
                        }
                    }
                } catch (Exception ignored) {
                }
            });
            responder.setDaemon(true);
            responder.start();

            boolean timedOut = false;
            try {
                ControlClient.waitUntilReady(paths, null, Duration.ofMillis(300));
            } catch (IOException expected) {
                timedOut = true;
                assertTrue(expected.getMessage() != null
                        && expected.getMessage().contains("cache-scan"),
                        "timeout message should include stalled phase: "
                                + expected.getMessage());
            }
            assertTrue(timedOut,
                    "waitUntilReady must time out when progress stalls");
        } finally {
            Files.deleteIfExists(paths.getControlStatusFile());
        }
    }

    private static void writeControlStatus(Path statusFile, int port,
            String token, String state, String phase) throws IOException {
        Files.createDirectories(statusFile.getParent());
        Properties props = new Properties();
        props.setProperty("host", "127.0.0.1");
        props.setProperty("port", Integer.toString(port));
        props.setProperty("token", token);
        props.setProperty("pid", Long.toString(ProcessHandle.current().pid()));
        props.setProperty("state", state);
        props.setProperty("phase", phase);
        try (OutputStream out = Files.newOutputStream(statusFile)) {
            props.store(out, "test control status");
        }
    }

    private static void readHttpHeaders(Socket client) throws IOException {
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
        String line;
        while ((line = reader.readLine()) != null && !line.isEmpty()) {
            // drain request headers
        }
    }

    private static void writeHttpJson(Socket client, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = client.getOutputStream();
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static int count(List<String> values, String expected) {
        int count = 0;
        for (String value : values) {
            if (expected.equals(value)) {
                count++;
            }
        }
        return count;
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            });
        } catch (java.io.UncheckedIOException error) {
            throw error.getCause();
        }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private static void assertFalse(boolean value, String message) {
        if (value) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(Object expected, Object actual,
            String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected
                    + ", actual=" + actual);
        }
    }
}
