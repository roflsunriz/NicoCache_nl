import Lake
open Lake DSL

package «cache-reader» where
  leanOptions := #[
    ⟨`autoImplicit, false⟩
  ]

@[default_target]
lean_lib «CacheReader» where
  roots := #[`CacheReader]
