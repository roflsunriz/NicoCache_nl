import NicoCacheLocalFiltersPerf.Workload

namespace NicoCacheLocalFiltersPerf.HeaderObserver

open NicoCacheLocalFiltersPerf.Workload

/-!
# CommonHeader Mutation Coalescing

This state machine is the intended implementation contract for
local/05_nicocache_menu.js. A MutationObserver notification only marks a
reconciliation as pending. The next animation frame, or its 64 ms fallback,
consumes that pending flag once, so a burst cannot cause one complete
CommonHeader traversal per mutation.
-/

structure HeaderScheduler where
  scheduled : Bool
  reconciliations : Nat
  deriving DecidableEq, Repr

def enqueue (state : HeaderScheduler) : HeaderScheduler :=
  { scheduled := true, reconciliations := state.reconciliations }

def runAnimationFrame (state : HeaderScheduler) : HeaderScheduler :=
  if state.scheduled then
    { scheduled := false, reconciliations := state.reconciliations + 1 }
  else
    state

/-- The timeout fallback has the same once-only transition as a rendered frame.
    A later animation frame observes a cleared pending flag and is a no-op. -/
def runFallback (state : HeaderScheduler) : HeaderScheduler :=
  runAnimationFrame state

theorem enqueue_is_idempotent (state : HeaderScheduler) :
    enqueue (enqueue state) = enqueue state := by
  cases state
  rfl

theorem one_frame_consumes_a_mutation_burst (state : HeaderScheduler) :
    (runAnimationFrame (enqueue (enqueue state))).reconciliations =
      state.reconciliations + 1 := by
  cases state
  rfl

theorem fallback_then_late_frame_does_not_duplicate_reconciliation (state : HeaderScheduler) :
    (runAnimationFrame (runFallback (enqueue state))).reconciliations =
      state.reconciliations + 1 := by
  cases state
  rfl

/-- Upper bound when notifications are distributed over a fixed number of
    animation frames: one reconciliation per active frame, never one per
    notification. -/
def coalescedHeaderScans (mutationNotifications activeFrames : Nat) : Nat :=
  Nat.min mutationNotifications activeFrames

def postFixHeaderWork (workload : BrowserFilterWorkload) (activeFrames : Nat) : Nat :=
  coalescedHeaderScans workload.mutationNotifications activeFrames *
    (workload.commonHeaderAnchors + 1)

theorem coalesced_scans_are_bounded_by_notifications (mutations frames : Nat) :
    coalescedHeaderScans mutations frames ≤ mutations :=
  Nat.min_le_left _ _

/-- At 60 rendered frames for the documented 1,000-notification SPA burst,
    frame coalescing cuts the modeled CommonHeader traversal work by more than
    tenfold. -/
theorem audit_workload_header_work_improves_by_more_than_tenfold :
    postFixHeaderWork auditWorkload 60 * 10 < headerRescanWork auditWorkload := by
  decide

end NicoCacheLocalFiltersPerf.HeaderObserver
