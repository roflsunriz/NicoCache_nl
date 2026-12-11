import NicoCacheLocalFiltersPerf

open NicoCacheLocalFiltersPerf.Analysis
open NicoCacheLocalFiltersPerf.Workload
open NicoCacheLocalFiltersPerf.HeaderObserver

def main : IO Unit := do
  IO.println s!"pre-fix dominant path: {baselineDominantNames.head!}"
  IO.println s!"pre-fix CommonHeader work units: {selectedPreFixWork}"
  IO.println s!"one-frame coalesced work units: {selectedPostFixWorkForOneRenderBurst}"
  IO.println s!"60-frame conservative bound: {postFixHeaderWork auditWorkload 60}"
