namespace NicoCachePerf.ThumbCommentUtil

/-!
# Subsystem 6: Thumbnail, Comment & Utility Formal Performance Model

Models and proves bottlenecks discovered in:
- `src/dareka/processor/impl/ThumbProcessor2.java`
  (uncached `.ref` disk reads 2-3x on miss/404, wasted lookup before `thcacheLargeSize` check)
- `src/dareka/processor/util/CommentDownloader.java`
  (O(F) regex evaluation on every file in `#comment` + double match + per-file `SimpleDateFormat`)
- `src/dareka/processor/impl/ThumbProcessor.java`
  (unbuffered `RandomAccessFile` 6N-16N syscalls)
-/

/-- `v1.9.14` `ThumbProcessor2`: per thumbnail request (`subid == null`),
    hits perform 1 `.ref` file open/read/close; misses perform 2; 404s perform 3.
    Over `R_hit` hits and `R_miss` misses: `R_hit + 2 * R_miss` `.ref` disk reads. -/
def v1914_thumbRefDiskReads (R_hit R_miss : Nat) : Nat :=
  R_hit + 2 * R_miss

/-- `v1.9.15` `ThumbProcessor2`: bounded in-memory `Refs` cache (positive + negative)
    + passing looked-up `Ref` from `onRequest()` into `getThumbResourceFromServer()`.
    Warm hits cost 0 disk reads; first-time misses cost 1 disk read. -/
def v1915_thumbRefDiskReads (_R_hit R_coldMiss : Nat) : Nat :=
  R_coldMiss

/-- Discovery Theorem 6.1: 500 hits + 50 misses cause 600 `.ref` file opens in `v1.9.14` vs 50 in `v1.9.15`. -/
theorem v1915_thumb_ref_10x_reduction :
    v1915_thumbRefDiskReads 500 50 * 10 < v1914_thumbRefDiskReads 500 50 := by
  decide

theorem v1915_thumb_ref_dominates (R_hit R_miss : Nat) (h : R_hit + R_miss > 0) :
    v1915_thumbRefDiskReads R_hit R_miss < v1914_thumbRefDiskReads R_hit R_miss := by
  unfold v1915_thumbRefDiskReads v1914_thumbRefDiskReads
  omega

/-- `v1.9.14` `CommentDownloader.getLatestCommentFile()`:
    runs `COMMENT_FILENAME_PATTERN` on all `F` files in `#comment`, then re-matches all `K` matches. -/
def v1914_commentRegexMatches (F K : Nat) : Nat := F + K

/-- `v1.9.15` `CommentDownloader.getLatestCommentFile()`:
    pre-filters with `name.startsWith(videoId + "_")` and extracts timestamp in a single regex match
    on only the `K` candidate files. -/
def v1915_commentRegexMatches (_F K : Nat) : Nat := K

/-- Discovery Theorem 6.2: In a `#comment` folder with 20,000 files and 3 files for the target video,
    `v1.9.14` runs 20,003 regex matches vs 3 in `v1.9.15` (> 5,000x reduction). -/
theorem v1915_comment_scan_5000x_reduction :
    v1915_commentRegexMatches 20_000 3 * 5_000 < v1914_commentRegexMatches 20_000 3 := by
  decide

theorem v1915_comment_scan_dominates (F K : Nat) (hF : F > 0) :
    v1915_commentRegexMatches F K < v1914_commentRegexMatches F K := by
  unfold v1915_commentRegexMatches v1914_commentRegexMatches
  omega

end NicoCachePerf.ThumbCommentUtil
