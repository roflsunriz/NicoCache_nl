namespace NicoCachePerf.CmafStreaming

/-!
# Subsystem 3: CMAF / Domand Streaming Formal Performance Model

Models and proves bottlenecks discovered in:
- `src/dareka/processor/impl/CmafCachingProcessor.java`
  (`ChunkListener.mightEndCache` O(S^2) rescan, `reportCachingProgress` O(S^2) stat loop,
   `deleteOnExit` heap leak, 4 KiB `decrypt` loop)
- `src/dareka/processor/impl/DomandCVIEntry.java`
  (`mightVideoSegmentsComplete` eager `debugFormat()`)
- `src/dareka/processor/impl/CacheManager.java`
  (`HlsTmpSegments.create` `toURI()` stats, `debugFormat` O(S^2) string concat)
-/

/-- Typical segment count for a 30-minute HLS video (3s segments). -/
def TYPICAL_SEGMENTS : Nat := 600

/-- `v1.9.14` `stat()` syscalls over a single video of `S` segments:
    - `mightEndCache()` calls `rescanCachedSegments()` -> `HlsTmpSegments.create()`:
      `2 * S` stats (`toURI()` + `exists()`) on EVERY segment completion -> `2 * S * S`.
    - `reportCachingProgress()` calls `getCachedSegmentBytes()`:
      `2 * k` stats (`isFile()` + `length()`) for `k = 1..S` -> `S * (S + 1)`.
    Total = `3 * S * S + S`. -/
def v1914_cmafSegmentStats (S : Nat) : Nat :=
  2 * S * S + S * (S + 1)

/-- `v1.9.15` `stat()` syscalls over a single video of `S` segments:
    - `HlsTmpSegments.create()` runs once when playlist is written: `S` stats (no `toURI()`).
    - Each `addCachedSegment()` records `file.length()` once: `S` stats.
    - `reportCachingProgress()` reads incremental `cachedSegmentBytes`: `0` stats.
    Total = `2 * S`. -/
def v1915_cmafSegmentStats (S : Nat) : Nat :=
  2 * S

/-- Discovery Theorem 3.1: At S = 600 segments, `v1.9.14` issues > 1,000,000 `stat()` syscalls
    for a single video download (exceeding 100x linear budget `10 * S`). -/
theorem v1914_cmaf_stat_storm_bottleneck :
    v1914_cmafSegmentStats TYPICAL_SEGMENTS > 1_000_000 := by
  decide

/-- Dominance Theorem 3.1: For any video with `S ≥ 100` segments, `v1.9.15` reduces
    `stat()` syscalls by more than 100x (`O(S^2) -> O(S)`). -/
theorem v1915_cmaf_stat_100x_reduction (S : Nat) (hS : S ≥ 100) :
    v1915_cmafSegmentStats S * 100 < v1914_cmafSegmentStats S := by
  unfold v1915_cmafSegmentStats v1914_cmafSegmentStats
  have h1 : 100 * S ≤ S * S := Nat.mul_le_mul_right S hS
  have h2 : 2 * S * S = 2 * (S * S) := Nat.mul_assoc 2 S S
  have h3 : S * (S + 1) ≥ S := Nat.le_mul_of_pos_right S (by omega)
  omega

/-- `v1.9.14` M3U8 full disk reads + parses per video: `S` (once per segment). -/
def v1914_m3u8Parses (S : Nat) : Nat := S
/-- `v1.9.15` M3U8 full disk reads + parses per video: `1` (on playlist write). -/
def v1915_m3u8Parses (_S : Nat) : Nat := 1

theorem v1915_m3u8_parse_dominates (S : Nat) (hS : S > 1) :
    v1915_m3u8Parses S < v1914_m3u8Parses S := by
  unfold v1915_m3u8Parses v1914_m3u8Parses
  omega

/-- `v1.9.14` `ChunkListener` `deleteOnExit()` leaked strings over `V` videos of `S` segments. -/
def v1914_deleteOnExitLeakedStrings (V S : Nat) : Nat := 2 * V * S
def v1915_deleteOnExitLeakedStrings (_V _S : Nat) : Nat := 0

/-- Discovery Theorem 3.2: Watching 100 videos (600 segs each) leaks 120,000 strings permanently. -/
theorem v1914_deleteOnExit_heap_leak :
    v1914_deleteOnExitLeakedStrings 100 TYPICAL_SEGMENTS ≥ 120_000 := by
  decide

theorem v1915_deleteOnExit_zero_leak (V S : Nat) :
    v1915_deleteOnExitLeakedStrings V S = 0 := rfl

/-- `v1.9.14` `ChunkListener.decrypt()` uses 4 KiB buffer; `v1.9.15` uses 64 KiB buffer (16x fewer syscalls). -/
def v1914_decryptSyscalls (segBytes : Nat) : Nat := 2 * ((segBytes + 4095) / 4096)
def v1915_decryptSyscalls (segBytes : Nat) : Nat := 2 * ((segBytes + 65535) / 65536)

theorem v1915_decrypt_10x_fewer_syscalls (segBytes : Nat) (h : segBytes ≥ 131072) :
    v1915_decryptSyscalls segBytes * 10 < v1914_decryptSyscalls segBytes := by
  unfold v1915_decryptSyscalls v1914_decryptSyscalls
  omega

/-! ## Algebraic Correctness: Incremental `HlsTmpSegments` Byte Accumulator -/

/-- Abstract incremental segment tracker:
    `cached` maps segment name to recorded byte size, `totalBytes` is maintained in O(1). -/
structure SegTracker where
  entries : List (String × Nat)
  totalBytes : Nat
  deriving DecidableEq, Repr

def SegTracker.sumSizes (entries : List (String × Nat)) : Nat :=
  entries.foldl (fun acc p => acc + p.2) 0

def SegTracker.invariant (t : SegTracker) : Prop :=
  t.totalBytes = SegTracker.sumSizes t.entries

def SegTracker.empty : SegTracker :=
  { entries := [], totalBytes := 0 }

def SegTracker.containsKey (entries : List (String × Nat)) (k : String) : Bool :=
  entries.any (fun p => p.1 == k)

/-- Incremental `addCachedSegment`: if `k` is not yet recorded, add `(k, sz)` and increment `totalBytes` by `sz`. -/
def SegTracker.add (t : SegTracker) (k : String) (sz : Nat) : SegTracker :=
  if SegTracker.containsKey t.entries k then
    t
  else
    { entries := t.entries ++ [(k, sz)]
      totalBytes := t.totalBytes + sz }

private theorem foldl_add_append (xs : List (String × Nat)) (p : String × Nat) (init : Nat) :
    (xs ++ [p]).foldl (fun acc q => acc + q.2) init =
    xs.foldl (fun acc q => acc + q.2) init + p.2 := by
  induction xs generalizing init with
  | nil => simp
  | cons a as ih => simp [ih]

/-- Invariant Theorem: `SegTracker.add` preserves `totalBytes = sumSizes entries` in O(1) time. -/
theorem segTracker_add_preserves_invariant (t : SegTracker) (k : String) (sz : Nat)
    (h : t.invariant) : (t.add k sz).invariant := by
  unfold SegTracker.add
  split
  · exact h
  · unfold SegTracker.invariant SegTracker.sumSizes at *
    dsimp only
    rw [foldl_add_append]
    omega

end NicoCachePerf.CmafStreaming
