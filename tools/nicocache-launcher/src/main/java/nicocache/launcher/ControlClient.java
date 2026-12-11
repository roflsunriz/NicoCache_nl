package nicocache.launcher;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ControlClient {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();
    private static final Pattern JSON_STRING_STATUS =
            Pattern.compile("\"status\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern JSON_STRING_PHASE =
            Pattern.compile("\"phase\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern JSON_STRING_PROBLEM =
            Pattern.compile("\"problem\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern JSON_LONG_PROGRESS_SEQUENCE =
            Pattern.compile("\"progressSequence\"\\s*:\\s*(\\d+)");
    private static final Pattern JSON_LONG_SCANNED_ENTRIES =
            Pattern.compile("\"scannedEntries\"\\s*:\\s*(\\d+)");

    private ControlClient() {
    }

    static Properties readStatus(Path statusFile) throws IOException {
        if (!Files.isRegularFile(statusFile)) {
            throw new IOException("本体の管理状態ファイルがありません: " + statusFile);
        }
        Properties properties = new Properties();
        try (var input = Files.newInputStream(statusFile)) {
            properties.load(input);
        }
        requireProperty(properties, "host");
        requireProperty(properties, "port");
        requireProperty(properties, "token");
        requireProperty(properties, "pid");
        return properties;
    }

    static Properties readStatusIfPresent(Path statusFile) {
        try {
            return readStatus(statusFile);
        } catch (IOException error) {
            return null;
        }
    }

    static boolean isAlive(Properties status) {
        if (status == null) {
            return false;
        }
        try {
            long pid = Long.parseLong(status.getProperty("pid"));
            return ProcessHandle.of(pid).map(ProcessHandle::isAlive)
                    .orElse(false);
        } catch (NumberFormatException error) {
            return false;
        }
    }

    static boolean isReady(Properties status) {
        return isAlive(status)
                && "running".equals(status.getProperty("state"));
    }

    static HttpResponse<String> getStatus(LauncherPaths paths)
            throws IOException, InterruptedException {
        return request(paths, "GET", "/api/control/status");
    }

    static HttpResponse<String> ping(LauncherPaths paths)
            throws IOException, InterruptedException {
        return request(paths, "GET", "/api/control/ping");
    }

    static HttpResponse<String> post(LauncherPaths paths, String endpoint)
            throws IOException, InterruptedException {
        return request(paths, "POST", endpoint);
    }

    static void waitUntilReady(LauncherPaths paths, Process process,
            Duration timeout) throws IOException {
        long timeoutNanos = timeout.toNanos();
        long deadline = System.nanoTime() + timeoutNanos;
        boolean controlReachable = false;
        long lastProgressSequence = -1L;
        String lastPhase = null;
        IOException last = null;
        while (System.nanoTime() < deadline) {
            if (process != null && !process.isAlive()) {
                throw new IOException("本体が起動直後に終了しました");
            }
            Properties status = readStatusIfPresent(paths.getControlStatusFile());
            boolean starting = false;
            if (isAlive(status)) {
                if ("degraded".equals(status.getProperty("state"))) {
                    throw new IOException("本体は起動しましたがプロキシーを提供できません: "
                            + status.getProperty("problem", "unknown"));
                }
                try {
                    HttpResponse<String> response = getStatus(paths);
                    if (response.statusCode() == 200) {
                        String body = response.body();
                        String reportedState = extractJsonString(
                                JSON_STRING_STATUS, body,
                                status.getProperty("state", "unknown"));
                        if ("running".equals(reportedState)) {
                            return;
                        }
                        if ("degraded".equals(reportedState)) {
                            String problem = extractJsonString(
                                    JSON_STRING_PROBLEM, body,
                                    status.getProperty("problem", "unknown"));
                            throw new IOException(
                                    "本体は起動しましたがプロキシーを提供できません: "
                                            + problem);
                        }
                        starting = true;
                        String phase = extractJsonString(
                                JSON_STRING_PHASE, body,
                                status.getProperty("phase", ""));
                        long progressSequence = extractJsonLong(
                                JSON_LONG_PROGRESS_SEQUENCE, body, -1L);
                        long scannedEntries = extractJsonLong(
                                JSON_LONG_SCANNED_ENTRIES, body, -1L);
                        boolean progressed = !controlReachable
                                || (progressSequence >= 0L
                                        && progressSequence != lastProgressSequence)
                                || (!phase.isEmpty() && !phase.equals(lastPhase));
                        controlReachable = true;
                        if (progressed) {
                            if (progressSequence >= 0L) {
                                lastProgressSequence = progressSequence;
                            }
                            if (!phase.isEmpty()) {
                                lastPhase = phase;
                            }
                            deadline = System.nanoTime() + timeoutNanos;
                        }
                        StringBuilder detail = new StringBuilder(
                                "本体のプロキシー準備中です: state=").append(reportedState);
                        if (!phase.isEmpty()) {
                            detail.append(", phase=").append(phase);
                        }
                        if (scannedEntries >= 0L) {
                            detail.append(", scannedEntries=").append(scannedEntries);
                        }
                        last = new IOException(detail.toString());
                    } else {
                        last = new IOException("管理APIの応答が不正です: "
                                + response.statusCode());
                    }
                } catch (IOException | InterruptedException error) {
                    if (error instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                        throw new IOException("管理APIの待機が中断されました", error);
                    }
                    IOException ioError = (IOException) error;
                    if (ioError.getMessage() != null
                            && ioError.getMessage().startsWith(
                                    "本体は起動しましたがプロキシーを提供できません:")) {
                        throw ioError;
                    }
                    last = ioError;
                }
            }
            long maxPollMillis = Math.max(25L, timeout.toMillis() / 4L);
            sleep(Math.min(starting ? 500L : 100L, maxPollMillis));
        }
        String message = controlReachable
                ? "本体の起動処理が時間内に完了しませんでした"
                        + (lastPhase != null && !lastPhase.isEmpty()
                                ? " (phase=" + lastPhase + ")"
                                : "")
                : "本体の管理APIが時間内に起動しませんでした";
        throw new IOException(message, last);
    }

    static void waitForExit(Properties status, Duration timeout)
            throws InterruptedException {
        if (status == null) {
            return;
        }
        long pid;
        try {
            pid = Long.parseLong(status.getProperty("pid"));
        } catch (NumberFormatException error) {
            return;
        }
        ProcessHandle handle = ProcessHandle.of(pid).orElse(null);
        if (handle == null) {
            return;
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        while (handle.isAlive() && System.nanoTime() < deadline) {
            Thread.sleep(100L);
        }
    }

    private static HttpResponse<String> request(LauncherPaths paths,
            String method, String endpoint)
            throws IOException, InterruptedException {
        Properties status = readStatus(paths.getControlStatusFile());
        String host = status.getProperty("host");
        if (!"127.0.0.1".equals(host)) {
            throw new IOException("管理APIの接続先がループバックではありません");
        }
        int port;
        try {
            port = Integer.parseInt(status.getProperty("port"));
        } catch (NumberFormatException error) {
            throw new IOException("管理APIのポート番号が不正です", error);
        }
        if (port < 1 || port > 65535) {
            throw new IOException("管理APIのポート番号が不正です: " + port);
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://" + host + ":" + port + endpoint))
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + status.getProperty("token"));
        if ("POST".equals(method)) {
            builder.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            builder.GET();
        }
        return HTTP_CLIENT.send(builder.build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String extractJsonString(Pattern pattern, String body,
            String fallback) {
        if (body == null) {
            return fallback;
        }
        Matcher matcher = pattern.matcher(body);
        return matcher.find() ? matcher.group(1) : fallback;
    }

    private static long extractJsonLong(Pattern pattern, String body,
            long fallback) {
        if (body == null) {
            return fallback;
        }
        Matcher matcher = pattern.matcher(body);
        if (!matcher.find()) {
            return fallback;
        }
        try {
            return Long.parseLong(matcher.group(1));
        } catch (NumberFormatException error) {
            return fallback;
        }
    }

    private static void requireProperty(Properties properties, String key)
            throws IOException {
        if (properties.getProperty(key) == null
                || properties.getProperty(key).isBlank()) {
            throw new IOException("管理APIの状態ファイルに " + key
                    + " がありません");
        }
    }

    private static void sleep(long milliseconds) throws IOException {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("管理APIの待機が中断されました", error);
        }
    }
}
