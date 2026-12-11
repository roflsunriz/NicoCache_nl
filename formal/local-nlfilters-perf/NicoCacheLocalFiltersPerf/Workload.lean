import NicoCacheLocalFiltersPerf.AssetManifest

namespace NicoCacheLocalFiltersPerf.Workload

open NicoCacheLocalFiltersPerf.AssetManifest

/-!
# Pre-fix Performance Workload

The figures below are explicit workload assumptions rather than timing claims.
They count operations whose multiplicity is fixed by the source structure:
DOM/header traversals, anchor work, callback delivery, retained popup slots,
visible management rows, and parser-rule applications.

The important discovery input is that the pre-fix CommonHeader observer performs
one reconciliation for every document mutation notification. Other hot paths
already batch or bound their work in the current source.
-/

structure BrowserFilterWorkload where
  mutationNotifications : Nat
  commonHeaderAnchors : Nat
  cacheAnchors : Nat
  cacheBatches : Nat
  watchTransitions : Nat
  watchListeners : Nat
  hookItems : Nat
  hooksPerItem : Nat
  popupOpenings : Nat
  popupCapacity : Nat
  visibleCacheEntries : Nat
  filterRules : Nat
  filterFixtures : Nat
  deriving DecidableEq, Repr

/-- A deliberately mixed SPA workload: a 1,000-node render burst, 24 header
    links, batched cache badges, bounded popup reuse, and the 40-rule/3-fixture
    Lab corpus currently tracked by this repository. -/
def auditWorkload : BrowserFilterWorkload :=
  { mutationNotifications := 1000
    commonHeaderAnchors := 24
    cacheAnchors := 512
    cacheBatches := 8
    watchTransitions := 20
    watchListeners := 8
    hookItems := 100
    hooksPerItem := 2
    popupOpenings := 24
    popupCapacity := 12
    visibleCacheEntries := 50
    filterRules := 40
    filterFixtures := 3 }

structure CostCandidate where
  name : String
  role : AssetRole
  sourcePaths : List String
  workUnits : Nat
  deriving DecidableEq, Repr

def pathsForRole (role : AssetRole) : List String :=
  (trackedAssets.filter fun asset => decide (asset.role = role)).map fun asset => asset.path

/-- Pre-fix source behavior in local/05_nicocache_menu.js:
    every global MutationObserver callback traverses the CommonHeader again. -/
def headerRescanWork (workload : BrowserFilterWorkload) : Nat :=
  workload.mutationNotifications * (workload.commonHeaderAnchors + 1)

/-- local/15_cached_link_color.js and local/20_watchpage.js coalesce discovered
    elements before their API work; only anchors plus completed batches remain. -/
def cachePresentationWork (workload : BrowserFilterWorkload) : Nat :=
  workload.cacheAnchors + workload.cacheBatches

/-- nllib_watch.js delivers listeners per watch-navigation event. -/
def watchLifecycleWork (workload : BrowserFilterWorkload) : Nat :=
  workload.watchTransitions * workload.watchListeners

/-- The 08/11 hook path is scoped to collected items rather than a full document
    rescan, so its cost is item-by-hook. -/
def mutationHookWork (workload : BrowserFilterWorkload) : Nat :=
  workload.hookItems * workload.hooksPerItem

/-- overlib_mini.js and popThumb.js cap retained popup entries with LRU reuse. -/
def popupWork (workload : BrowserFilterWorkload) : Nat :=
  workload.popupOpenings * workload.popupCapacity

/-- The cache manager renders only its visible page of entries. -/
def managementUiWork (workload : BrowserFilterWorkload) : Nat :=
  workload.visibleCacheEntries

/-- The Lab checks every currently parsed rule against each supplied fixture. -/
def filterLabWork (workload : BrowserFilterWorkload) : Nat :=
  workload.filterRules * workload.filterFixtures

def passiveWork (_workload : BrowserFilterWorkload) : Nat := 0

def roleWork (workload : BrowserFilterWorkload) : AssetRole → Nat
  | .commonHeader => headerRescanWork workload
  | .cachePresentation => cachePresentationWork workload
  | .watchLifecycle => watchLifecycleWork workload
  | .mutationHooks => mutationHookWork workload
  | .popup => popupWork workload
  | .managementUi => managementUiWork workload
  | .filterLab => filterLabWork workload
  | .passive => passiveWork workload

def roleName : AssetRole → String
  | .commonHeader => "common-header-global-mutation-rescan"
  | .cachePresentation => "cache-presentation-batch"
  | .watchLifecycle => "watch-lifecycle-listeners"
  | .mutationHooks => "mutation-hook-items"
  | .popup => "popup-lru"
  | .managementUi => "management-ui-visible-page"
  | .filterLab => "nlfilter-lab-corpus"
  | .passive => "passive-delivery-assets"

def auditedRoles : List AssetRole :=
  [ .commonHeader
  , .cachePresentation
  , .watchLifecycle
  , .mutationHooks
  , .popup
  , .managementUi
  , .filterLab
  , .passive ]

def candidateForRole (workload : BrowserFilterWorkload) (role : AssetRole) : CostCandidate :=
  { name := roleName role
    role
    sourcePaths := pathsForRole role
    workUnits := roleWork workload role }

def baselineCandidates : List CostCandidate :=
  auditedRoles.map (candidateForRole auditWorkload)

def maximumWork (candidates : List CostCandidate) : Nat :=
  candidates.foldl (fun current candidate => Nat.max current candidate.workUnits) 0

def dominantCandidates (candidates : List CostCandidate) : List CostCandidate :=
  candidates.filter fun candidate => candidate.workUnits == maximumWork candidates

def baselineDominantCandidates : List CostCandidate :=
  dominantCandidates baselineCandidates

def isTrackedPath (path : String) : Bool :=
  (trackedAssets.map fun asset => asset.path).contains path

def allCandidateSourcePaths : List String :=
  baselineCandidates.foldr (fun candidate paths => candidate.sourcePaths ++ paths) []

theorem every_candidate_source_is_tracked :
    baselineCandidates.all (fun candidate => candidate.sourcePaths.all isTrackedPath) = true := by
  decide

theorem baseline_models_every_role :
    baselineCandidates.length = auditedRoles.length := by
  decide

theorem every_tracked_asset_projects_to_an_audited_cost_candidate :
    trackedAssets.all (fun asset => allCandidateSourcePaths.contains asset.path) = true := by
  decide

end NicoCacheLocalFiltersPerf.Workload
