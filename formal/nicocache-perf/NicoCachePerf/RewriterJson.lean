namespace NicoCachePerf.RewriterJson

/-!
# Subsystem 2: Rewriter, nlFilter, Regex, TextUtil & JSON Formal Performance Model

Models and proves bottlenecks discovered in:
- `src/dareka/common/TextUtil.java` (`unescapeJSON` O(N*E) in-place replace, `escapeJSON` `String.format`)
- `src/dareka/common/json/Json.java` (`JsonTypeException` control flow, unconditional `unescapeJSON`)
- `src/dareka/processor/impl/RewriterProcessor.java` (stale `rwSize` bug, double HTML decode)
- `src/dareka/processor/impl/EasyRewriter.java` (per-match `Pattern.compile`, eager `DiskFreeSpace`)
- `src/dareka/common/regex/NestMatcher.java` (3x `conPattern` execution + per-match `Pattern.compile`)
-/

/-- `v1.9.14` `TextUtil.unescapeJSON`: in-place `StringBuilder.replace()` shifts the
    remaining suffix for each of `E` escapes across a string of length `N`.
    Average suffix length ≥ N / 2 gives ≥ (N * E) / 2 character moves. -/
def v1914_unescapeJsonMoves (N E : Nat) : Nat :=
  N + (N * E) / 2

/-- `v1.9.15` `TextUtil.unescapeJSON`: single-pass copy into fresh `StringBuilder`
    (0 moves when `E = 0` via `indexOf('\\') < 0` fast-path; at most `N` moves when `E > 0`). -/
def v1915_unescapeJsonMoves (N E : Nat) : Nat :=
  if E = 0 then 0 else N

/-- Discovery Theorem 2.1: A 10,000-char Japanese JSON string with 2,000 `\uXXXX` escapes
    incurs > 10,000,000 char shifts in `v1.9.14` (exceeding 1000x linear budget). -/
theorem v1914_unescapeJson_quadratic_bottleneck :
    v1914_unescapeJsonMoves 10_000 2_000 > 10_000 * 1000 := by
  decide

/-- Dominance Theorem 2.1: For any `N > 0` and `E ≥ 4`, `v1.9.15` moves strictly less than
    half the characters of `v1.9.14` (and asymptotically O(N) vs O(N*E)). -/
theorem v1915_unescapeJson_dominates (N E : Nat) (hN : N > 0) (hE : E ≥ 4) :
    v1915_unescapeJsonMoves N E * 2 < v1914_unescapeJsonMoves N E := by
  unfold v1915_unescapeJsonMoves v1914_unescapeJsonMoves
  have hEne : E ≠ 0 := by omega
  simp only [hEne, ↓reduceIte]
  have hmul : 4 * N ≤ N * E := by
    calc 4 * N = N * 4 := Nat.mul_comm 4 N
    _ ≤ N * E := Nat.mul_le_mul_left N hE
  omega

/-- Fast-path identity theorem: when no backslash exists (`E = 0`), `v1.9.15` performs 0 character copies. -/
theorem v1915_unescapeJson_zero_copy_fastpath (N : Nat) :
    v1915_unescapeJsonMoves N 0 = 0 := rfl

/-- `v1.9.14` `RewriterProcessor.onRequest()`: stale `rwSize > 0` buffers & decodes `L` bytes
    even when `rewriters` is empty after `easyRewriter` returns 0 matched filters. -/
def v1914_unmatchedBufferedBytes (L : Nat) : Nat := 3 * L
def v1915_unmatchedBufferedBytes (_L : Nat) : Nat := 0

/-- Discovery Theorem 2.2: A 512 KiB unmatched response wastes 1.5 MiB buffering in `v1.9.14`. -/
theorem v1914_rewriter_stale_rwsize_bottleneck :
    v1914_unmatchedBufferedBytes (512 * 1024) > 1024 * 1024 := by
  decide

theorem v1915_rewriter_stale_rwsize_eliminated (L : Nat) (hL : L > 0) :
    v1915_unmatchedBufferedBytes L < v1914_unmatchedBufferedBytes L := by
  unfold v1915_unmatchedBufferedBytes v1914_unmatchedBufferedBytes
  omega

/-- `v1.9.14` `RewriterProcessor.doRewriter()` HTML charset sniffing: decodes full body `L` twice. -/
def v1914_htmlDecodeBytes (L : Nat) : Nat := 2 * L

/-- `v1.9.15` `RewriterProcessor.doRewriter()`: sniffs only `min(L, 4096)` prefix, then decodes `L` once. -/
def v1915_htmlDecodeBytes (L : Nat) : Nat := min L 4096 + L

/-- Dominance Theorem 2.3: For any HTML page > 4096 bytes, `v1.9.15` strictly reduces decoded bytes. -/
theorem v1915_html_decode_dominates (L : Nat) (hL : L > 4096) :
    v1915_htmlDecodeBytes L < v1914_htmlDecodeBytes L := by
  unfold v1915_htmlDecodeBytes v1914_htmlDecodeBytes
  omega

/-- `v1.9.14` `EasyRewriter`: `selectReplace` + `replaceStaticVariables` compile regexes per match,
    plus 5 unconditional regex passes in `doReplacement`. -/
def v1914_easyRewriterCompilesPerPage (M_idGroup M_static : Nat) : Nat :=
  2 * M_idGroup + 4 * M_static

def v1915_easyRewriterCompilesPerPage (_M_idGroup _M_static : Nat) : Nat := 0

/-- Discovery Theorem 2.4: A typical Niconico listing page (200 video IDs, 20 filters)
    triggers 480 `Pattern.compile` calls in `v1.9.14`. -/
theorem v1914_easyrewriter_compile_bottleneck :
    v1914_easyRewriterCompilesPerPage 200 20 ≥ 480 := by
  decide

theorem v1915_easyrewriter_compile_eliminated (a b : Nat) (h : a + b > 0) :
    v1915_easyRewriterCompilesPerPage a b < v1914_easyRewriterCompilesPerPage a b := by
  unfold v1915_easyRewriterCompilesPerPage v1914_easyRewriterCompilesPerPage
  omega

/-- `v1.9.14` `Json` optional key lookup: throws `JsonTypeException` (full stack fill, cost ~500 ops)
    per missing key `K_miss`. `v1.9.15` uses non-throwing `getValueOrNull` (cost 1). -/
def v1914_jsonMissingKeyCost (K_miss : Nat) : Nat := 500 * K_miss
def v1915_jsonMissingKeyCost (K_miss : Nat) : Nat := K_miss

theorem v1915_json_lookup_dominates (K : Nat) (hK : K > 0) :
    v1915_jsonMissingKeyCost K * 100 < v1914_jsonMissingKeyCost K := by
  unfold v1915_jsonMissingKeyCost v1914_jsonMissingKeyCost
  omega

/-- `v1.9.14` `NestMatcher.appendReplacement`: executes `conPattern` 3 times per match;
    `v1.9.15` reuses the match already found by `find()` (1 execution). -/
def v1914_nestMatcherPasses (M : Nat) : Nat := 3 * M
def v1915_nestMatcherPasses (M : Nat) : Nat := M

theorem v1915_nestMatcher_3x_reduction (M : Nat) :
    v1915_nestMatcherPasses M * 3 = v1914_nestMatcherPasses M := by
  unfold v1915_nestMatcherPasses v1914_nestMatcherPasses
  omega

end NicoCachePerf.RewriterJson
