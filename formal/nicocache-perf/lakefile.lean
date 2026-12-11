import Lake
open Lake DSL

package «nicocache-perf» where
  leanOptions := #[
    ⟨`autoImplicit, false⟩
  ]

@[default_target]
lean_lib «NicoCachePerf» where
  roots := #[`NicoCachePerf]
