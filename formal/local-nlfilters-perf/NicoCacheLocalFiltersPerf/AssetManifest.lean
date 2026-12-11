namespace NicoCacheLocalFiltersPerf.AssetManifest

/-!
# Source Asset Manifest

This is the formal scope boundary for the browser-local and nlFilter delivery
surface. The companion verifier compares these paths against tracked local and
nlFilters files, so a newly tracked asset cannot silently fall outside the
performance model.

A role is an executable cost boundary, not a language classification. Static
markup, CSS, documentation and configuration are represented by passive; their
runtime work is zero in this browser/filter workload model.
-/

inductive AssetRole where
  | commonHeader
  | cachePresentation
  | watchLifecycle
  | mutationHooks
  | popup
  | managementUi
  | filterLab
  | passive
  deriving DecidableEq, Repr

structure Asset where
  path : String
  role : AssetRole
  deriving DecidableEq, Repr

def localAssets : List Asset :=
  [ { path := "local/05_nicocache_menu.js", role := .commonHeader }
  , { path := "local/15_cached_link_color.js", role := .cachePresentation }
  , { path := "local/20_watchpage.js", role := .cachePresentation }
  , { path := "local/mime.types.default", role := .passive }
  , { path := "local/ncnl_cache_display.js", role := .cachePresentation }
  , { path := "local/nicocache-web/app.js", role := .managementUi }
  , { path := "local/nicocache-web/cache-manager.js", role := .managementUi }
  , { path := "local/nicocache-web/index.html", role := .managementUi }
  , { path := "local/nicocache-web/styles.css", role := .managementUi }
  , { path := "local/nl_cacheIcon.css", role := .cachePresentation }
  , { path := "local/nllib.js", role := .watchLifecycle }
  , { path := "local/nllib_watch.js", role := .watchLifecycle }
  , { path := "local/nllib_xsStorage.html", role := .watchLifecycle }
  , { path := "local/overlib_mini.js", role := .popup }
  , { path := "local/popThumb.js", role := .popup }
  ]

def nlFilterAssets : List Asset :=
  [ { path := "nlFilters/.gitignore", role := .passive }
  , { path := "nlFilters/01_globalFilter.txt", role := .watchLifecycle }
  , { path := "nlFilters/05_topBarFilter.txt", role := .commonHeader }
  , { path := "nlFilters/08_MutationObserverHooks.txt", role := .mutationHooks }
  , { path := "nlFilters/09_thumbInfoFilterBase.txt", role := .popup }
  , { path := "nlFilters/10_thumbInfoFilterLegacyLinks.txt", role := .popup }
  , { path := "nlFilters/11_thumbInfoFilterVideoLinks.txt", role := .mutationHooks }
  , { path := "nlFilters/15_thumbInfoFilterCache.txt", role := .cachePresentation }
  , { path := "nlFilters/20_watchFilter.txt", role := .watchLifecycle }
  , { path := "nlFilters/AGENTS.md", role := .passive }
  , { path := "nlFilters/CHANGELOG.md", role := .passive }
  , { path := "nlFilters/how-to-update.md", role := .passive }
  , { path := "nlFilters/tools/nlfilter-lab/README.md", role := .passive }
  , { path := "nlFilters/tools/nlfilter-lab/fixtures/anime.html", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/fixtures/search.html", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/fixtures/watch.html", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/nlfilter-lab.ps1", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/parser-baseline.properties", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/Diagnostic.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/DynamicPatternSupport.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/FilterEngine.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/FilterParser.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/FilterRule.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/HeadlessRunner.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/Json.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/LabServer.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/Main.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/ParseResult.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/ParserCompatibility.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/ParserConformance.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/ProductionParserOracle.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/RepositoryFilters.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/SimulationContext.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/SimulationRequest.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/src/nlfilterlab/SimulationResult.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/tests/cache-display-performance.test.js", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/tests/nlfilterlab/NlFilterLabTests.java", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/web/app.js", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/web/index.html", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/web/preview-bootstrap.js", role := .filterLab }
  , { path := "nlFilters/tools/nlfilter-lab/web/styles.css", role := .filterLab }
  ]

def trackedAssets : List Asset :=
  localAssets ++ nlFilterAssets

def hasCostModel : AssetRole → Bool
  | .commonHeader => true
  | .cachePresentation => true
  | .watchLifecycle => true
  | .mutationHooks => true
  | .popup => true
  | .managementUi => true
  | .filterLab => true
  | .passive => true

theorem local_asset_count : localAssets.length = 15 := by
  decide

theorem nlfilter_asset_count : nlFilterAssets.length = 41 := by
  decide

theorem tracked_asset_count : trackedAssets.length = 56 := by
  decide

theorem tracked_paths_are_unique :
    (trackedAssets.map fun asset => asset.path).Nodup := by
  decide

theorem every_tracked_asset_has_a_cost_model :
    trackedAssets.all (fun asset => hasCostModel asset.role) = true := by
  decide

end NicoCacheLocalFiltersPerf.AssetManifest
