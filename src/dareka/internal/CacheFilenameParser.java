package dareka.internal;

/**
 * Single-pass, zero-backtracking cache filename and video-mode parser.
 *
 * <p>Formally verified in {@code formal/cache-reader/CacheReader/FilenameParser.lean}
 * to be equivalent to {@code CACHE_FILE_PATTERN}, {@code DMC_CACHE_FILE_PATTERN},
 * and {@code VIDEO_MODE_PATTERN} while eliminating per-file regex matching and
 * canonicalizing high-frequency string fields to minimize heap footprint at
 * tens of millions of cache entries.</p>
 */
public final class CacheFilenameParser {

    public static final class ParsedCacheFilename {
        public final boolean dmc;
        public final String id;
        public final String postfix;
        public final boolean low;
        public final String videoMode;
        public final int videoBitrate;
        public final int audioBitrate;
        public final String srcId;

        private ParsedCacheFilename(boolean dmc, String id, String postfix, boolean low,
                String videoMode, int videoBitrate, int audioBitrate, String srcId) {
            this.dmc = dmc;
            this.id = id;
            this.postfix = postfix;
            this.low = low;
            this.videoMode = videoMode;
            this.videoBitrate = videoBitrate;
            this.audioBitrate = audioBitrate;
            this.srcId = srcId;
        }
    }

    public static final class ParsedVideoMode {
        public static final ParsedVideoMode ZERO = new ParsedVideoMode(0, false);

        public final int height;
        public final boolean dmcLow;

        public ParsedVideoMode(int height, boolean dmcLow) {
            this.height = height;
            this.dmcLow = dmcLow;
        }
    }

    private static final String EXT_FLV = ".flv";
    private static final String EXT_SWF = ".swf";
    private static final String EXT_MP4 = ".mp4";
    private static final String EXT_HLS = ".hls";

    private CacheFilenameParser() {
    }

    /**
     * Sound prefilter proven in {@code kulow_prefilter_sound}:
     * if {@code "kulow"} does not occur in {@code filename}, {@code fixKuLow} is a no-op.
     */
    public static boolean mightBeKuLow(String filename) {
        return filename != null && filename.indexOf("kulow") >= 0;
    }

    /**
     * Parses a cache filename (without {@code nltmp_} prefix) in a single O(L) pass.
     *
     * @return parsed fields, or {@code null} if the filename does not match Classic or DMC format
     */
    public static ParsedCacheFilename parse(String filename) {
        if (filename == null) {
            return null;
        }
        int len = filename.length();
        // Minimum valid filename is e.g. "sm1.mp4" (7 chars).
        if (len < 7) {
            return null;
        }

        // 1. Extension prefilter (last 4 chars)
        int extStart = len - 4;
        if (filename.charAt(extStart) != '.') {
            return null;
        }
        String ext = matchExtension(filename, extStart);
        if (ext == null) {
            return null;
        }

        // 2. Parse smid: [a-z]{2}[0-9]{1,9}
        if (!isAsciiLower(filename.charAt(0)) || !isAsciiLower(filename.charAt(1))) {
            return null;
        }
        int pos = 2;
        int digitStart = pos;
        while (pos < extStart && isAsciiDigit(filename.charAt(pos))) {
            pos++;
        }
        int digitCount = pos - digitStart;
        if (digitCount < 1 || digitCount > 9) {
            return null;
        }
        String id = filename.substring(0, pos);

        // 3. Optional low / kulow marker
        boolean isLow = false;
        boolean isKuLow = false;
        if (pos + 3 <= extStart && filename.regionMatches(pos, "low", 0, 3)) {
            isLow = true;
            pos += 3;
        } else if (pos + 5 <= extStart && filename.regionMatches(pos, "kulow", 0, 5)) {
            isKuLow = true;
            pos += 5;
        }

        // 4. Dispatch: DMC starts with '[', Classic has '_' or reaches extStart directly.
        if (pos < extStart && filename.charAt(pos) == '[') {
            if (ext == EXT_SWF) {
                return null;
            }
            return parseDmcTail(filename, id, ext, isLow, pos + 1, extStart);
        }

        // Classic cannot have "kulow" or ".hls"
        if (isKuLow || ext == EXT_HLS) {
            return null;
        }
        if (pos == extStart) {
            return new ParsedCacheFilename(false, id, ext, isLow, null, 0, 0, null);
        }
        if (filename.charAt(pos) == '_') {
            if (containsLineTerminator(filename, pos + 1, extStart)) {
                return null;
            }
            return new ParsedCacheFilename(false, id, ext, isLow, null, 0, 0, null);
        }
        return null;
    }

    private static ParsedCacheFilename parseDmcTail(String filename, String id, String ext,
            boolean isLow, int pos, int extStart) {
        // videoMode: [\w-]+
        int modeStart = pos;
        while (pos < extStart && isWordOrHyphen(filename.charAt(pos))) {
            pos++;
        }
        if (pos == modeStart || pos >= extStart || filename.charAt(pos) != ',') {
            return null;
        }
        String videoMode = canonicalVideoMode(filename.substring(modeStart, pos));
        pos++; // skip ','

        // First number: \d+
        int num1Start = pos;
        while (pos < extStart && isAsciiDigit(filename.charAt(pos))) {
            pos++;
        }
        if (pos == num1Start || pos >= extStart) {
            return null;
        }

        int videoBitrate;
        int audioBitrate;
        char sep = filename.charAt(pos);
        if (sep == ',') {
            // Optional videoBitrate present: (?:,(\d+))?,(\d+)
            int num1End = pos;
            pos++; // skip second ','
            int num2Start = pos;
            while (pos < extStart && isAsciiDigit(filename.charAt(pos))) {
                pos++;
            }
            if (pos == num2Start || pos >= extStart || filename.charAt(pos) != ']') {
                return null;
            }
            Integer vb = parseNonNegativeInt(filename, num1Start, num1End);
            Integer ab = parseNonNegativeInt(filename, num2Start, pos);
            if (vb == null || ab == null) {
                return null;
            }
            videoBitrate = vb;
            audioBitrate = ab;
        } else if (sep == ']') {
            Integer ab = parseNonNegativeInt(filename, num1Start, pos);
            if (ab == null) {
                return null;
            }
            videoBitrate = 0;
            audioBitrate = ab;
        } else {
            return null;
        }
        pos++; // skip ']'

        // Remaining before extStart must match (\w*?)(?:_(.*))?
        // Lazy \w*? stops at the first '_' if present; all chars before that '_' must be \w.
        int srcStart = pos;
        int firstUnderscore = -1;
        for (int i = pos; i < extStart; i++) {
            char c = filename.charAt(i);
            if (c == '_') {
                firstUnderscore = i;
                break;
            }
            if (!isWordChar(c)) {
                return null;
            }
        }
        String srcId;
        if (firstUnderscore >= 0) {
            if (containsLineTerminator(filename, firstUnderscore + 1, extStart)) {
                return null;
            }
            srcId = firstUnderscore == srcStart ? "" : filename.substring(srcStart, firstUnderscore);
        } else {
            srcId = srcStart == extStart ? "" : filename.substring(srcStart, extStart);
        }
        return new ParsedCacheFilename(true, id, ext, isLow, videoMode, videoBitrate, audioBitrate, srcId);
    }

    /**
     * Parses {@code videoMode} matching {@code (\d++)p?(_low|-lowest|-mid)?} without regex.
     */
    public static ParsedVideoMode parseVideoMode(String videoMode) {
        if (videoMode == null || videoMode.isEmpty()) {
            return ParsedVideoMode.ZERO;
        }
        int len = videoMode.length();
        int pos = 0;
        while (pos < len && isAsciiDigit(videoMode.charAt(pos))) {
            pos++;
        }
        if (pos == 0) {
            return ParsedVideoMode.ZERO;
        }
        int digitEnd = pos;
        if (pos < len && videoMode.charAt(pos) == 'p') {
            pos++;
        }
        boolean dmcLow;
        int rem = len - pos;
        if (rem == 0) {
            dmcLow = false;
        } else if (rem == 4 && videoMode.regionMatches(pos, "_low", 0, 4)) {
            dmcLow = true;
        } else if (rem == 7 && videoMode.regionMatches(pos, "-lowest", 0, 7)) {
            dmcLow = true;
        } else if (rem == 4 && videoMode.regionMatches(pos, "-mid", 0, 4)) {
            dmcLow = false;
        } else {
            return ParsedVideoMode.ZERO;
        }
        int height = Integer.parseInt(videoMode, 0, digitEnd, 10);
        return new ParsedVideoMode(height, dmcLow);
    }

    /** Bounded canonicalization for common 2-char video ID prefixes. */
    public static String canonicalType(String type) {
        if (type == null) {
            return null;
        }
        switch (type) {
        case "sm": return "sm";
        case "so": return "so";
        case "nm": return "nm";
        case "za": return "za";
        case "zb": return "zb";
        case "co": return "co";
        case "ax": return "ax";
        case "ca": return "ca";
        case "cw": return "cw";
        case "fz": return "fz";
        case "na": return "na";
        case "yo": return "yo";
        default: return type;
        }
    }

    /** Bounded canonicalization for common cache postfixes. */
    public static String canonicalPostfix(String postfix) {
        if (postfix == null) {
            return null;
        }
        switch (postfix) {
        case EXT_HLS: return EXT_HLS;
        case EXT_MP4: return EXT_MP4;
        case EXT_FLV: return EXT_FLV;
        case EXT_SWF: return EXT_SWF;
        default: return postfix;
        }
    }

    /** Bounded canonicalization for common DMC/Domand video modes. */
    public static String canonicalVideoMode(String videoMode) {
        if (videoMode == null) {
            return null;
        }
        switch (videoMode) {
        case "1080p": return "1080p";
        case "720p": return "720p";
        case "720p-mid": return "720p-mid";
        case "540p": return "540p";
        case "480p": return "480p";
        case "360p": return "360p";
        case "360p_low": return "360p_low";
        case "360p-lowest": return "360p-lowest";
        case "240p": return "240p";
        case "144p": return "144p";
        default: return videoMode;
        }
    }

    private static String matchExtension(String s, int extStart) {
        char c1 = s.charAt(extStart + 1);
        char c2 = s.charAt(extStart + 2);
        char c3 = s.charAt(extStart + 3);
        if (c1 == 'h' && c2 == 'l' && c3 == 's') {
            return EXT_HLS;
        }
        if (c1 == 'm' && c2 == 'p' && c3 == '4') {
            return EXT_MP4;
        }
        if (c1 == 'f' && c2 == 'l' && c3 == 'v') {
            return EXT_FLV;
        }
        if (c1 == 's' && c2 == 'w' && c3 == 'f') {
            return EXT_SWF;
        }
        return null;
    }

    private static boolean isAsciiLower(char c) {
        return c >= 'a' && c <= 'z';
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isWordChar(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == '_';
    }

    private static boolean isWordOrHyphen(char c) {
        return isWordChar(c) || c == '-';
    }

    private static boolean containsLineTerminator(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029') {
                return true;
            }
        }
        return false;
    }

    private static Integer parseNonNegativeInt(String s, int start, int end) {
        long val = 0L;
        for (int i = start; i < end; i++) {
            val = val * 10L + (s.charAt(i) - '0');
            if (val > Integer.MAX_VALUE) {
                return null;
            }
        }
        return (int) val;
    }
}
