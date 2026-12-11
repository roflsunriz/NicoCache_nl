namespace CacheReader.TotalSize

variable {K : Type}

/-- Canonical key-value map represented as an association list with unique keys. -/
abbrev SizeMap (K : Type) := List (K × Nat)

def lookup [DecidableEq K] (m : SizeMap K) (k : K) : Option Nat :=
  match m with
  | [] => none
  | (k', v) :: rest => if k' = k then some v else lookup rest k

def erase [DecidableEq K] (m : SizeMap K) (k : K) : SizeMap K :=
  match m with
  | [] => []
  | (k', v) :: rest => if k' = k then erase rest k else (k', v) :: erase rest k

def put [DecidableEq K] (m : SizeMap K) (k : K) (v : Nat) : SizeMap K :=
  (k, v) :: erase m k

def mapTotalSize (m : SizeMap K) : Nat :=
  match m with
  | [] => 0
  | (_, v) :: rest => v + mapTotalSize rest

/-- Invariant: keys in `m` are pairwise distinct. -/
def UniqueKeys [DecidableEq K] : SizeMap K → Prop
  | [] => True
  | (k, _) :: rest => lookup rest k = none ∧ UniqueKeys rest

theorem lookup_erase_self [DecidableEq K] (m : SizeMap K) (k : K) :
    lookup (erase m k) k = none := by
  induction m with
  | nil => rfl
  | cons kv rest ih =>
    rcases kv with ⟨k', v⟩
    simp only [erase]
    by_cases h : k' = k
    · simp [h, ih]
    · simp [h, lookup, ih]

theorem lookup_erase_ne [DecidableEq K] (m : SizeMap K) {k1 k2 : K} (hne : k1 ≠ k2) :
    lookup (erase m k1) k2 = lookup m k2 := by
  induction m with
  | nil => rfl
  | cons kv rest ih =>
    rcases kv with ⟨k', v⟩
    simp only [erase, lookup]
    by_cases h1 : k' = k1
    · subst h1
      have h2 : k' ≠ k2 := hne
      simp [h2, ih]
    · by_cases h2 : k' = k2
      · subst h2
        simp [Ne.symm hne, lookup]
      · simp [h1, h2, lookup, ih]

theorem uniqueKeys_erase [DecidableEq K] (m : SizeMap K) (k : K) (hu : UniqueKeys m) :
    UniqueKeys (erase m k) := by
  induction m with
  | nil => trivial
  | cons kv rest ih =>
    rcases kv with ⟨k', v⟩
    rcases hu with ⟨hnot, hrest⟩
    simp only [erase]
    by_cases h : k' = k
    · simp only [h, ↓reduceIte]
      exact ih hrest
    · simp only [h, ↓reduceIte, UniqueKeys]
      constructor
      · rw [lookup_erase_ne rest (Ne.symm h)]
        exact hnot
      · exact ih hrest

theorem uniqueKeys_put [DecidableEq K] (m : SizeMap K) (k : K) (v : Nat) (hu : UniqueKeys m) :
    UniqueKeys (put m k v) := by
  exact ⟨lookup_erase_self m k, uniqueKeys_erase m k hu⟩

/-- Key lemma: removing `k` reduces `mapTotalSize` by `lookup m k` (or 0 if absent). -/
theorem mapTotalSize_erase_add_lookup [DecidableEq K] (m : SizeMap K) (k : K) (hu : UniqueKeys m) :
    mapTotalSize (erase m k) + (lookup m k).getD 0 = mapTotalSize m := by
  induction m with
  | nil => rfl
  | cons kv rest ih =>
    rcases kv with ⟨k', v⟩
    rcases hu with ⟨hnot, hrest⟩
    simp only [erase, lookup, mapTotalSize]
    by_cases h : k' = k
    · subst h
      simp only [↓reduceIte, Option.getD_some]
      have hnone : lookup rest k' = none := hnot
      have herase := ih hrest
      rw [hnone] at herase
      simp only [Option.getD_none, Nat.add_zero] at herase
      rw [herase, Nat.add_comm]
    · simp only [h, ↓reduceIte, mapTotalSize]
      have herase := ih hrest
      omega

/-- Streaming state: tracks `(sizesMap, runningTotal)` where `runningTotal` is updated in O(1)
    by `runningTotal + newSize - oldSize` without rescanning all entries. -/
structure StreamingState (K : Type) where
  sizes : SizeMap K
  total : Nat

def streamingPut [DecidableEq K] (st : StreamingState K) (k : K) (newSize : Nat) : StreamingState K :=
  let oldSize := (lookup st.sizes k).getD 0
  { sizes := put st.sizes k newSize
    total := st.total + newSize - oldSize }

def streamingRemove [DecidableEq K] (st : StreamingState K) (k : K) : StreamingState K :=
  let oldSize := (lookup st.sizes k).getD 0
  { sizes := erase st.sizes k
    total := st.total - oldSize }

/-- Main theorem 1: O(1) streaming insert/overwrite preserves exact `total = mapTotalSize sizes`. -/
theorem streamingPut_preserves_totalSize [DecidableEq K]
    (st : StreamingState K) (k : K) (newSize : Nat)
    (hu : UniqueKeys st.sizes) (ht : st.total = mapTotalSize st.sizes) :
    (streamingPut st k newSize).total = mapTotalSize (streamingPut st k newSize).sizes := by
  simp only [streamingPut, put, mapTotalSize]
  have hlemma := mapTotalSize_erase_add_lookup st.sizes k hu
  omega

/-- Main theorem 2: O(1) streaming remove preserves exact `total = mapTotalSize sizes`. -/
theorem streamingRemove_preserves_totalSize [DecidableEq K]
    (st : StreamingState K) (k : K)
    (hu : UniqueKeys st.sizes) (ht : st.total = mapTotalSize st.sizes) :
    (streamingRemove st k).total = mapTotalSize (streamingRemove st k).sizes := by
  simp only [streamingRemove]
  have hlemma := mapTotalSize_erase_add_lookup st.sizes k hu
  omega

/-- Main theorem 3: Folding any stream of scanned `(key, size)` pairs with `streamingPut`
    produces the exact same total size as summing the final deduplicated map. -/
theorem streamingScan_eq_mapTotalSize [DecidableEq K] (entries : List (K × Nat)) :
    let finalState := entries.foldl (fun st kv => streamingPut st kv.1 kv.2) ⟨[], 0⟩
    finalState.total = mapTotalSize finalState.sizes := by
  suffices ∀ (es : List (K × Nat)) (st : StreamingState K),
      UniqueKeys st.sizes →
      st.total = mapTotalSize st.sizes →
      let res := es.foldl (fun s kv => streamingPut s kv.1 kv.2) st
      res.total = mapTotalSize res.sizes by
    exact this entries ⟨[], 0⟩ trivial rfl
  intro es
  induction es with
  | nil =>
    intro st _ ht
    exact ht
  | cons kv rest ih =>
    intro st hu ht
    exact ih (streamingPut st kv.1 kv.2)
      (uniqueKeys_put st.sizes kv.1 kv.2 hu)
      (streamingPut_preserves_totalSize st kv.1 kv.2 hu ht)

end CacheReader.TotalSize
