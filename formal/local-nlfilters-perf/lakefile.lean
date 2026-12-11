import Lake
open Lake DSL

package «local-nlfilters-perf» where
  leanOptions := #[
    ⟨`autoImplicit, false⟩
  ]

@[default_target]
lean_lib «NicoCacheLocalFiltersPerf» where
  roots := #[`NicoCacheLocalFiltersPerf]

lean_exe localNlFiltersPerfAudit where
  root := `Audit
