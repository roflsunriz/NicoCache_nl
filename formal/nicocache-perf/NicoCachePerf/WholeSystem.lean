import NicoCachePerf.NetworkHttp
import NicoCachePerf.RewriterJson
import NicoCachePerf.CmafStreaming
import NicoCachePerf.CacheApiSearch
import NicoCachePerf.GuiLogWebSocket
import NicoCachePerf.ThumbCommentUtil

namespace NicoCachePerf.WholeSystem

/-!
# NicoCache_nl Whole-System Performance Bottleneck Discovery & Dominance Theorem

Aggregates all 6 subsystems of NicoCache_nl into a single mechanically-checked
workload profile representing a realistic heavy user session:
- 1,000 HTTP requests (1 KiB headers, 100 with `Content-Length`, 1 MiB `.gz` local asset)
- 10,000-char JSON string with 2,000 `\uXXXX` escapes + 200-ID listing page rewrite
- 1 CMAF/Domand 30-min video stream (600 segments)
- 1 Web API batch query (`B = 256`, `K = 1`, `S = 600`) + regex search (`N = 50,000`, `D = 100`)
- 1,000 log lines after `debug.log` hits 1 MiB cap + 1,024-event WS burst
- 500 thumbnail hits + 50 misses + `#comment` lookup in 20,000-file directory

Proves that `v1.9.15` strictly dominates `v1.9.14` across EVERY subsystem simultaneously.
-/

structure BottleneckRecord where
  subsystem : String
  component : String
  v1914Cost : Nat
  v1915Cost : Nat
  deriving Repr

/-- Machine-checked registry of all discovered primary bottlenecks across the entire codebase. -/
def discoveredBottlenecks : List BottleneckRecord :=
  [ { subsystem := "NetworkHttp"
      component := "HttpHeader.init monitor ops (H=1024)"
      v1914Cost := NetworkHttp.v1914_headerMonitorOps 1024
      v1915Cost := NetworkHttp.v1915_headerMonitorOps 1024 }
  , { subsystem := "NetworkHttp"
      component := "URLResource + HttpRequestHeader Pattern.compile (10k reqs)"
      v1914Cost := NetworkHttp.v1914_httpRegexCompiles 10_000 1_000
      v1915Cost := NetworkHttp.v1915_httpRegexCompiles 10_000 1_000 }
  , { subsystem := "NetworkHttp"
      component := "LocalFileResource.getDecodedLength read() calls (1 MiB)"
      v1914Cost := NetworkHttp.v1914_gzipReadCalls (1024 * 1024)
      v1915Cost := NetworkHttp.v1915_gzipReadCalls (1024 * 1024) }
  , { subsystem := "RewriterJson"
      component := "TextUtil.unescapeJSON char shifts (N=10000, E=2000)"
      v1914Cost := RewriterJson.v1914_unescapeJsonMoves 10_000 2_000
      v1915Cost := RewriterJson.v1915_unescapeJsonMoves 10_000 2_000 }
  , { subsystem := "RewriterJson"
      component := "RewriterProcessor stale rwSize wasted bytes (512 KiB)"
      v1914Cost := RewriterJson.v1914_unmatchedBufferedBytes (512 * 1024)
      v1915Cost := RewriterJson.v1915_unmatchedBufferedBytes (512 * 1024) }
  , { subsystem := "RewriterJson"
      component := "EasyRewriter per-match Pattern.compile (200 IDs, 20 filters)"
      v1914Cost := RewriterJson.v1914_easyRewriterCompilesPerPage 200 20
      v1915Cost := RewriterJson.v1915_easyRewriterCompilesPerPage 200 20 }
  , { subsystem := "RewriterJson"
      component := "Json missing-key exception overhead (K=10)"
      v1914Cost := RewriterJson.v1914_jsonMissingKeyCost 10
      v1915Cost := RewriterJson.v1915_jsonMissingKeyCost 10 }
  , { subsystem := "CmafStreaming"
      component := "CmafCachingProcessor segment stat() storm (S=600)"
      v1914Cost := CmafStreaming.v1914_cmafSegmentStats 600
      v1915Cost := CmafStreaming.v1915_cmafSegmentStats 600 }
  , { subsystem := "CmafStreaming"
      component := "ChunkListener deleteOnExit leaked strings (100 videos)"
      v1914Cost := CmafStreaming.v1914_deleteOnExitLeakedStrings 100 600
      v1915Cost := CmafStreaming.v1915_deleteOnExitLeakedStrings 100 600 }
  , { subsystem := "CacheApiSearch"
      component := "CmafCacheInfo statCache bypass disk stats (B=256, S=600)"
      v1914Cost := CacheApiSearch.v1914_apiQueryDiskStats 256 1 600
      v1915Cost := CacheApiSearch.v1915_apiQueryDiskStats 256 1 600 }
  , { subsystem := "CacheApiSearch"
      component := "SearchRewriter getPathFromFile O(N*D) steps (N=50k, D=100)"
      v1914Cost := CacheApiSearch.v1914_regexSearchDirSteps 50_000 100
      v1915Cost := CacheApiSearch.v1915_regexSearchDirSteps 50_000 100 }
  , { subsystem := "GuiLogWebSocket"
      component := "BoundedLogFile disk I/O after 1 MiB cap (1000 lines)"
      v1914Cost := GuiLogWebSocket.v1914_boundedLogIoBytes 1_000 GuiLogWebSocket.LOG_MAX_BYTES
      v1915Cost := GuiLogWebSocket.v1915_boundedLogIoBytes 1_000 128 GuiLogWebSocket.LOG_MAX_BYTES }
  , { subsystem := "GuiLogWebSocket"
      component := "GuiLogWebSocketServer burst WS frames (1024 events)"
      v1914Cost := GuiLogWebSocket.v1914_wsFramesForBurst 1024
      v1915Cost := GuiLogWebSocket.v1915_wsFramesForBurst 1024 }
  , { subsystem := "ThumbCommentUtil"
      component := "ThumbProcessor2 .ref disk reads (500 hits, 50 misses)"
      v1914Cost := ThumbCommentUtil.v1914_thumbRefDiskReads 500 50
      v1915Cost := ThumbCommentUtil.v1915_thumbRefDiskReads 500 50 }
  , { subsystem := "ThumbCommentUtil"
      component := "CommentDownloader regex matches (20k files, 3 matches)"
      v1914Cost := ThumbCommentUtil.v1914_commentRegexMatches 20_000 3
      v1915Cost := ThumbCommentUtil.v1915_commentRegexMatches 20_000 3 }
  ]

/-- Master Verification Theorem: Every single discovered bottleneck across all 6 subsystems
    is strictly improved by at least 10x in `v1.9.15`. -/
theorem all_discovered_bottlenecks_improved_by_at_least_10x :
    discoveredBottlenecks.all (fun b => b.v1915Cost * 10 < b.v1914Cost) = true := by
  decide

/-- Total number of mechanically verified primary bottlenecks across NicoCache_nl. -/
theorem discovered_bottleneck_count :
    discoveredBottlenecks.length = 15 := by
  decide

end NicoCachePerf.WholeSystem
