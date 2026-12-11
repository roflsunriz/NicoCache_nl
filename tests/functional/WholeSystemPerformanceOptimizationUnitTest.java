package functional;

import dareka.common.TextUtil;
import dareka.common.json.Json;
import dareka.common.json.JsonArray;
import dareka.common.json.JsonObject;
import dareka.common.json.JsonTypeException;
import dareka.common.json.JsonValue;
import dareka.common.regex.JavaMatcher;
import dareka.common.regex.JavaPattern;
import dareka.internal.ClientAccessPolicy;
import dareka.processor.HttpHeader;
import dareka.processor.HttpRequestHeader;
import dareka.processor.impl.VideoDescriptor;
import dareka.processor.util.CommentDownloader;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

final class WholeSystemPerformanceOptimizationUnitTest {
    private WholeSystemPerformanceOptimizationUnitTest() {
    }

    static void run() throws Exception {
        testTextUtilCorrectnessAndLinearity();
        testJsonNonThrowingLookupsAndRoundTrip();
        testHttpHeaderAndContentLengthValidation();
        testClientAccessPolicyCacheInvalidation();
        testVideoDescriptorCompareTo();
        testNestMatcherPrimitiveStack();
        testCommentDownloaderPrefixFilter();
    }

    private static void testTextUtilCorrectnessAndLinearity() {
        // Fast-path identity when no escape is present
        String plain = "hello world 12345";
        assertSame(plain, TextUtil.unescapeJSON(plain), "unescapeJSON fast-path");
        assertSame(plain, TextUtil.escapeJSON(plain), "escapeJSON fast-path");
        assertSame(plain, TextUtil.unescapeHTML(plain), "unescapeHTML fast-path");
        assertSame(plain, TextUtil.escapeHTML(plain), "escapeHTML fast-path");
        assertSame(plain, TextUtil.replaceER(plain), "replaceER fast-path");

        // Exact equivalence for escapes
        assertEquals("a\nb\tc\"d\\e/fあ",
                TextUtil.unescapeJSON("a\\nb\\tc\\\"d\\\\e\\/f\\u3042"),
                "unescapeJSON escapes");
        assertEquals("\\uZZZZ",
                TextUtil.unescapeJSON("\\uZZZZ"),
                "unescapeJSON invalid unicode escape");
        assertEquals("\\u3042\\n\\\"\\/",
                TextUtil.escapeJSON("あ\n\"/"),
                "escapeJSON escapes");
        assertEquals("& < > \" ' A &unknown;",
                TextUtil.unescapeHTML("&amp; &lt; &gt; &quot; &apos; &#65; &unknown;"),
                "unescapeHTML entities");
        assertEquals("&amp;&lt;&gt;&quot;&#039;",
                TextUtil.escapeHTML("&<>\"'"),
                "escapeHTML entities");

        // Char-loop predicates
        assertTrue(TextUtil.isVideoId("sm9"), "isVideoId sm9");
        assertTrue(TextUtil.isVideoId("so123456789"), "isVideoId 9 digits");
        assertFalse(TextUtil.isVideoId("sm1234567890"), "isVideoId 10 digits rejected");
        assertFalse(TextUtil.isVideoId("SM9"), "isVideoId uppercase rejected");
        assertTrue(TextUtil.isThreadId("1234567890"), "isThreadId 10 digits");
        assertFalse(TextUtil.isThreadId("123456789"), "isThreadId 9 digits rejected");
        assertTrue(TextUtil.isBlank(" \t\r\n\u3000"), "isBlank whitespace");
        assertFalse(TextUtil.isBlank(" a "), "isBlank non-blank");

        // Linearity check: 4,000 \u3042 escapes (24,000 chars) must complete rapidly
        StringBuilder heavy = new StringBuilder(24000);
        for (int i = 0; i < 4000; i++) {
            heavy.append("\\u3042");
        }
        long startNanos = System.nanoTime();
        String decoded = TextUtil.unescapeJSON(heavy.toString());
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        assertEquals(4000, decoded.length(), "heavy unescapeJSON decoded length");
        assertEquals('あ', decoded.charAt(0), "heavy unescapeJSON first char");
        assertEquals('あ', decoded.charAt(3999), "heavy unescapeJSON last char");
        assertTrue(elapsedMs < 500L, "unescapeJSON must be linear (elapsed=" + elapsedMs + "ms)");
    }

    private static void testJsonNonThrowingLookupsAndRoundTrip() {
        String raw = "{\"a\":{\"b\":\"hello\",\"flag\":true,\"off\":false,\"nil\":null},"
                + "\"arr\":[1,2],\"日本語\":\"値\"}";
        JsonObject root = Json.parseObject(raw);
        assertTrue(root != null, "parsed root");
        assertEquals("hello", root.getString("a", "b"), "existing string");
        assertTrue(root.getBoolean("a", "flag"), "existing true");
        assertFalse(root.getBoolean("a", "off"), "existing false");
        assertTrue(root.get("a", "nil").isNull(), "existing null");
        assertTrue(root.get("missing", "nested") == null, "missing nested returns null");
        assertTrue(root.getObject("a", "b") == null, "wrong type getObject returns null");
        assertTrue(root.getArray("a", "b") == null, "wrong type getArray returns null");
        assertTrue(root.getString("missing") == null, "missing getString returns null");

        // Strictly methods must still throw JsonTypeException (ABI contract)
        boolean threw = false;
        try {
            root.getObjectStrictly("a", "b");
        } catch (JsonTypeException expected) {
            threw = true;
        }
        assertTrue(threw, "getObjectStrictly must throw JsonTypeException");

        // Round-trip serialization
        String serialized = root.toJson();
        JsonObject reparsed = Json.parseObject(serialized);
        assertTrue(reparsed != null, "reparsed root");
        assertEquals("hello", reparsed.getString("a", "b"), "round-trip value");
        assertEquals("値", reparsed.getString("日本語"), "round-trip japanese key/value");
        JsonArray arr = reparsed.getArray("arr");
        assertTrue(arr != null && arr.size() == 2, "round-trip array");
    }

    private static void testHttpHeaderAndContentLengthValidation() throws Exception {
        String validReq = "POST http://example.com/upload HTTP/1.1\r\n"
                + "Host: example.com\r\n"
                + "Content-Length: 12345\r\n"
                + "X-Custom: value\r\n\r\n";
        HttpRequestHeader req = new HttpRequestHeader(
                new ByteArrayInputStream(validReq.getBytes(StandardCharsets.ISO_8859_1)));
        assertEquals(12345L, req.getContentLength(), "valid Content-Length");
        assertEquals("value", req.getMessageHeader("X-Custom"), "header value");

        String zeroReq = "POST http://example.com/upload HTTP/1.1\r\n"
                + "Host: example.com\r\n"
                + "Content-Length: 0\r\n\r\n";
        HttpRequestHeader reqZero = new HttpRequestHeader(
                new ByteArrayInputStream(zeroReq.getBytes(StandardCharsets.ISO_8859_1)));
        assertEquals(0L, reqZero.getContentLength(), "zero Content-Length");

        String[] invalidLengths = {"01", "-5", "12a", ""};
        for (String bad : invalidLengths) {
            String badReq = "POST http://example.com/upload HTTP/1.1\r\n"
                    + "Host: example.com\r\n"
                    + "Content-Length: " + bad + "\r\n\r\n";
            boolean rejected = false;
            try {
                new HttpRequestHeader(
                        new ByteArrayInputStream(badReq.getBytes(StandardCharsets.ISO_8859_1)));
            } catch (java.io.IOException expected) {
                rejected = true;
            }
            assertTrue(rejected, "invalid Content-Length must be rejected: " + bad);
        }

        // ThreadLocal SimpleDateFormat round-trip
        long epochSec = 1700000000L * 1000L;
        String dateStr = HttpHeader.getDateString(epochSec);
        assertEquals(epochSec, HttpHeader.parseDateString(dateStr), "HTTP date round-trip");
    }

    private static void testClientAccessPolicyCacheInvalidation() {
        byte[] lanA = new byte[] {10, 0, 0, 5};
        byte[] lanC = new byte[] {(byte) 192, (byte) 168, 1, 10};
        assertTrue(ClientAccessPolicy.isAllowedAddressBytes(lanA, "lanA"), "lanA allowed");
        assertFalse(ClientAccessPolicy.isAllowedAddressBytes(lanC, "lanA"), "lanC denied on lanA");
        // Switching policy string must immediately invalidate cached tokens
        assertTrue(ClientAccessPolicy.isAllowedAddressBytes(lanC, "lanC"), "lanC allowed after switch");
        assertFalse(ClientAccessPolicy.isAllowedAddressBytes(lanA, "lanC"), "lanA denied after switch");
    }

    private static void testVideoDescriptorCompareTo() {
        VideoDescriptor v1 = VideoDescriptor.newClassic("sm9", ".mp4", false);
        VideoDescriptor v2 = VideoDescriptor.newClassic("sm100", ".mp4", false);
        VideoDescriptor v3 = VideoDescriptor.newClassic("sm20", ".mp4", false);
        VideoDescriptor[] arr = new VideoDescriptor[] {v2, v3, v1};
        Arrays.sort(arr);
        assertEquals("sm9", arr[0].getId(), "sorted 0");
        assertEquals("sm20", arr[1].getId(), "sorted 1");
        assertEquals("sm100", arr[2].getId(), "sorted 2");
    }

    private static void testNestMatcherPrimitiveStack() {
        JavaPattern pat = JavaPattern.compile("$NEST(<div,.*?target.*?,</div>)");
        String html = "<div>outer<div>inner target</div></div>";
        JavaMatcher m = pat.matcher(html);
        assertTrue(m.find(), "NestMatcher must find inner div");
        assertEquals("<div>inner target</div>", m.group().toString(), "NestMatcher group");
        StringBuffer sb = new StringBuffer();
        m.appendReplacement(sb, "[$0]");
        m.appendTail(sb);
        assertEquals("<div>outer[<div>inner target</div>]</div>", sb.toString(), "NestMatcher $0 replacement");
    }

    private static void testCommentDownloaderPrefixFilter() throws Exception {
        Path tmpDir = Files.createTempDirectory("nicocache-comment-perf-");
        try {
            for (int i = 0; i < 200; i++) {
                Files.writeString(tmpDir.resolve("sm" + (10000 + i) + "_1700000000.xml"), "<packet/>");
            }
            Files.writeString(tmpDir.resolve("sm9_1700000100.xml"), "<packet>old</packet>");
            Files.writeString(tmpDir.resolve("sm9_1700000500.xml"), "<packet>new</packet>");
            File found = CommentDownloader.find(tmpDir.toFile(), "sm9", null);
            assertTrue(found != null, "CommentDownloader.find must find latest comment");
            assertEquals("sm9_1700000500.xml", found.getName(), "latest comment filename");
        } finally {
            try (var stream = Files.list(tmpDir)) {
                for (Path p : stream.collect(java.util.stream.Collectors.toList())) {
                    Files.deleteIfExists(p);
                }
            }
            Files.deleteIfExists(tmpDir);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertFalse(boolean condition, String message) {
        if (condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertSame(Object expected, Object actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + ": expected same reference");
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + ": expected=<" + expected + "> actual=<" + actual + ">");
        }
    }
}
