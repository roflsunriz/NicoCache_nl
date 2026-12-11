import NicoCacheLocalFiltersPerf.Workload
import NicoCacheLocalFiltersPerf.HeaderObserver

namespace NicoCacheLocalFiltersPerf.Analysis

open NicoCacheLocalFiltersPerf.AssetManifest
open NicoCacheLocalFiltersPerf.Workload
open NicoCacheLocalFiltersPerf.HeaderObserver

/-!
# Mechanical Bottleneck Selection

The selected item is computed from the pre-fix source model, before applying
the frame-coalescing transition. This prevents the implementation from choosing
a favorite optimization and adding a proof afterwards.
-/

def baselineDominantNames : List String :=
  baselineDominantCandidates.map fun candidate => candidate.name

theorem machine_selects_exactly_the_common_header_rescan :
    baselineDominantNames = ["common-header-global-mutation-rescan"] := by
  decide

theorem selected_role_is_backed_by_tracked_assets :
    (pathsForRole .commonHeader).all isTrackedPath = true := by
  decide

def selectedPreFixWork : Nat :=
  headerRescanWork auditWorkload

def selectedPostFixWorkForOneRenderBurst : Nat :=
  postFixHeaderWork auditWorkload 1

theorem one_render_burst_eliminates_the_notification_multiplier :
    selectedPostFixWorkForOneRenderBurst * auditWorkload.mutationNotifications =
      selectedPreFixWork := by
  decide

end NicoCacheLocalFiltersPerf.Analysis
