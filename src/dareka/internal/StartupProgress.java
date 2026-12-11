package dareka.internal;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Tracks core startup phase and cache scan progress for control API status. */
public final class StartupProgress {
    private static final AtomicReference<String> PHASE =
            new AtomicReference<>("initializing");
    private static final AtomicLong SCANNED_ENTRIES = new AtomicLong(0L);
    private static final AtomicLong SEQUENCE = new AtomicLong(0L);
    private static final AtomicLong UPDATED_AT_MILLIS =
            new AtomicLong(System.currentTimeMillis());

    private StartupProgress() {
    }

    public static void reset() {
        PHASE.set("initializing");
        SCANNED_ENTRIES.set(0L);
        SEQUENCE.incrementAndGet();
        UPDATED_AT_MILLIS.set(System.currentTimeMillis());
    }

    public static void setPhase(String phase) {
        PHASE.set(phase == null || phase.isBlank() ? "initializing" : phase);
        SEQUENCE.incrementAndGet();
        UPDATED_AT_MILLIS.set(System.currentTimeMillis());
    }

    public static void recordScannedEntry() {
        recordScannedEntries(1L);
    }

    public static void recordScannedEntries(long delta) {
        if (delta <= 0L) {
            return;
        }
        SCANNED_ENTRIES.addAndGet(delta);
        SEQUENCE.incrementAndGet();
        UPDATED_AT_MILLIS.set(System.currentTimeMillis());
    }

    public static String getPhase() {
        return PHASE.get();
    }

    public static long getScannedEntries() {
        return SCANNED_ENTRIES.get();
    }

    public static long getSequence() {
        return SEQUENCE.get();
    }

    public static long getUpdatedAtMillis() {
        return UPDATED_AT_MILLIS.get();
    }
}
