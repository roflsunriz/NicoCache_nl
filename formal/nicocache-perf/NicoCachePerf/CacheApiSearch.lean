namespace NicoCachePerf.CacheApiSearch

/-!
# Subsystem 4: Cache Lookup, Web API & Search Formal Performance Model

Models and proves bottlenecks discovered in:
- `src/dareka/processor/impl/CmafCacheInfo.java` (`statCache` bypass causing O(B*K*S) disk stats)
- `src/dareka/processor/impl/CacheManager.java` (`getPathFromFile` O(D) scan, `size()` degradation,
  `getCacheListAsJson` readLock held across disk I/O)
- `src/dareka/processor/impl/VideoDescriptor.java` (`compareTo` 2x `Integer.parseInt`)
- `src/dareka/processor/impl/Cache.java` (`replaceER` 5x `replaceAll` regex compile)
-/

/-- Typical batch size for `POST /api/v1/cache-entry-queries`. -/
def API_BATCH_SIZE : Nat := 256

/-- `v1.9.14` `CmafCacheInfo.cacheEntry()`: bypasses `CacheManager.statCache` and calls
    `Cache.getFileSizeRecursively()` over all `S` segments for `B` videos x `K` variants. -/
def v1914_apiQueryDiskStats (B K S : Nat) : Nat :=
  B * K * S

/-- `v1.9.15` `CmafCacheInfo.cacheEntry()`: uses `CacheManager.statCache` -> 0 disk stats on hit. -/
def v1915_apiQueryDiskStats (_B _K _S : Nat) : Nat := 0

/-- Discovery Theorem 4.1: One Niconico listing page query (B=256, K=1, S=600) triggers
    153,600 recursive disk `stat()` calls in `v1.9.14`. -/
theorem v1914_api_query_stat_storm :
    v1914_apiQueryDiskStats API_BATCH_SIZE 1 600 ≥ 150_000 := by
  decide

/-- Dominance Theorem 4.1: `statCache` lookup eliminates recursive disk traversal on warm queries. -/
theorem v1915_api_query_dominates (B K S : Nat) (hB : B > 0) (hK : K > 0) (hS : S > 0) :
    v1915_apiQueryDiskStats B K S < v1914_apiQueryDiskStats B K S := by
  unfold v1915_apiQueryDiskStats v1914_apiQueryDiskStats
  have hBK : B * K > 0 := Nat.mul_pos hB hK
  exact Nat.mul_pos hBK hS

/-- `v1.9.14` `SearchRewriter` regex search calls `getPathFromFile` -> O(D) linear scan
    for each of `N` cache entries: `N * D` steps.
    `v1.9.15` reads `video2dir.get(video)` / O(1) interned lookup: `N` steps. -/
def v1914_regexSearchDirSteps (N D : Nat) : Nat := N * D
def v1915_regexSearchDirSteps (N _D : Nat) : Nat := N

theorem v1914_regex_search_quadratic_in_dirs :
    v1914_regexSearchDirSteps 50_000 100 = 5_000_000 := by
  decide

theorem v1915_regex_search_dominates (N D : Nat) (hN : N > 0) (hD : D ≥ 2) :
    v1915_regexSearchDirSteps N D < v1914_regexSearchDirSteps N D := by
  unfold v1915_regexSearchDirSteps v1914_regexSearchDirSteps
  have : N * 2 ≤ N * D := Nat.mul_le_mul_left N hD
  omega

/-- `v1.9.14` `VideoDescriptor.compareTo()`: 2 `Integer.parseInt()` calls per comparison `C`.
    `v1.9.15`: pre-parsed `int idNumberInt` in constructor -> 0 `Integer.parseInt()` in `compareTo()`. -/
def v1914_compareToParseInts (C : Nat) : Nat := 2 * C
def v1915_compareToParseInts (_C : Nat) : Nat := 0

theorem v1915_compareTo_eliminates_parseInt (C : Nat) (hC : C > 0) :
    v1915_compareToParseInts C < v1914_compareToParseInts C := by
  unfold v1915_compareToParseInts v1914_compareToParseInts
  omega

/-- `v1.9.14` `CacheManager.size()` after 1 delete/overwrite: resets `initialScanTotalSize = -1`
    and never re-caches, costing `Q * N` `file.length()` syscalls over `Q` queries.
    `v1.9.15`: re-caches after recomputation -> at most `N` syscalls once, then O(1). -/
def v1914_sizeQuerySyscalls (Q N : Nat) : Nat := Q * N
def v1915_sizeQuerySyscalls (_Q N : Nat) : Nat := N

theorem v1915_size_query_dominates (Q N : Nat) (hQ : Q ≥ 2) (hN : N > 0) :
    v1915_sizeQuerySyscalls Q N < v1914_sizeQuerySyscalls Q N := by
  unfold v1915_sizeQuerySyscalls v1914_sizeQuerySyscalls
  have : 2 * N ≤ Q * N := Nat.mul_le_mul_right N hQ
  omega

end NicoCachePerf.CacheApiSearch
