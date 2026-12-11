namespace CacheReader.IncrementalIndex

/-- Abstract cache entry recorded for a directory. -/
structure CacheEntry where
  videoKey : String
  filePath : String
  size : Nat
  deriving DecidableEq, Repr

/-- Live filesystem view of a single directory. -/
structure LiveDir where
  dirPath : String
  mtime : Nat
  hasTmpOrKulow : Bool
  dotFolderSig : List (String × Nat × Nat) -- (filename, mtime, size)
  entries : List CacheEntry
  deriving DecidableEq, Repr

/-- Persisted snapshot of a single directory in `cache-index-v1.bin`. -/
structure DirSnapshot where
  dirPath : String
  mtime : Nat
  hasTmpOrKulow : Bool
  dotFolderSig : List (String × Nat × Nat)
  entries : List CacheEntry
  deriving DecidableEq, Repr

/-- Persisted binary index header + directory snapshots. -/
structure PersistedIndex where
  magicOk : Bool
  version : Nat
  checksumOk : Bool
  rootPath : String
  dirs : List DirSnapshot
  deriving DecidableEq, Repr

def CURRENT_VERSION : Nat := 1

/-- Lookup a directory snapshot by canonical directory path. -/
def findSnapshot (snaps : List DirSnapshot) (dirPath : String) : Option DirSnapshot :=
  snaps.find? (fun s => s.dirPath == dirPath)

/-- Safe index loader: rejects wrong magic, wrong version, bad CRC32, or wrong cache root. -/
def loadIndex (expectedRoot : String) (raw : Option PersistedIndex) : List DirSnapshot :=
  match raw with
  | none => []
  | some idx =>
      if idx.magicOk && idx.version == CURRENT_VERSION && idx.checksumOk && idx.rootPath == expectedRoot then
        idx.dirs
      else
        []

/-- A snapshot can be replayed without `readdir` / regex iff:
    1. Directory `mtime` matches,
    2. It contains no `nltmp_` or `kulow` entries (those always live-scan),
    3. All `.folder` file signatures `(name, mtime, size)` match. -/
def snapshotValid (live : LiveDir) (snap : DirSnapshot) : Bool :=
  !snap.hasTmpOrKulow &&
  snap.mtime == live.mtime &&
  snap.dotFolderSig == live.dotFolderSig

/-- Filesystem directory-mtime soundness invariant:
    if a snapshot passes `snapshotValid`, its entries equal the live directory's entries. -/
def DirMtimeSound (liveDirs : List LiveDir) (snaps : List DirSnapshot) : Prop :=
  ∀ d ∈ liveDirs, ∀ s, findSnapshot snaps d.dirPath = some s →
    snapshotValid d s = true → s.entries = d.entries

/-- Full scan (reference): reads every directory live. -/
def fullScan (liveDirs : List LiveDir) : List CacheEntry :=
  liveDirs.flatMap (fun d => d.entries)

/-- Incremental scan (optimized): replays valid snapshots and live-scans only invalidated directories. -/
def incrementalScanDir (snaps : List DirSnapshot) (d : LiveDir) : List CacheEntry :=
  match findSnapshot snaps d.dirPath with
  | some s => if snapshotValid d s then s.entries else d.entries
  | none => d.entries

def incrementalScan (liveDirs : List LiveDir) (snaps : List DirSnapshot) : List CacheEntry :=
  liveDirs.flatMap (incrementalScanDir snaps)

/-- Theorem 1 (Corrupt/missing/version-mismatch recovery):
    If the persisted index fails any validation check, `loadIndex` yields `[]`,
    and `incrementalScan` reduces identically to `fullScan`. -/
theorem incrementalScan_empty_eq_fullScan (liveDirs : List LiveDir) :
    incrementalScan liveDirs [] = fullScan liveDirs := by
  unfold incrementalScan fullScan incrementalScanDir findSnapshot
  rfl

theorem corrupt_index_fallback_sound (expectedRoot : String) (idx : PersistedIndex)
    (liveDirs : List LiveDir)
    (hBad : idx.magicOk = false ∨ idx.version ≠ CURRENT_VERSION ∨ idx.checksumOk = false ∨ idx.rootPath ≠ expectedRoot) :
    incrementalScan liveDirs (loadIndex expectedRoot (some idx)) = fullScan liveDirs := by
  have hEmpty : loadIndex expectedRoot (some idx) = [] := by
    unfold loadIndex
    rcases hBad with h1 | h2 | h3 | h4
    · simp [h1]
    · have hneq : (idx.version == CURRENT_VERSION) = false := beq_false_of_ne h2
      simp [hneq]
    · simp [h3]
    · have hneq : (idx.rootPath == expectedRoot) = false := beq_false_of_ne h4
      simp [hneq]
  rw [hEmpty]
  exact incrementalScan_empty_eq_fullScan liveDirs

/-- Theorem 2 (Incremental scan equivalence):
    Under the directory-mtime soundness invariant, `incrementalScan` produces the exact same
    entries as `fullScan` while skipping `readdir` and filename parsing on all unchanged directories. -/
theorem incrementalScan_eq_fullScan (liveDirs : List LiveDir) (snaps : List DirSnapshot)
    (hSound : DirMtimeSound liveDirs snaps) :
    incrementalScan liveDirs snaps = fullScan liveDirs := by
  unfold incrementalScan fullScan
  induction liveDirs with
  | nil => rfl
  | cons d rest ih =>
    simp only [List.flatMap_cons]
    have hHead : incrementalScanDir snaps d = d.entries := by
      unfold incrementalScanDir
      cases hFind : findSnapshot snaps d.dirPath with
      | none => rfl
      | some s =>
        by_cases hVal : snapshotValid d s = true
        · simp only [hVal, ↓reduceIte]
          exact hSound d (List.Mem.head rest) s hFind hVal
        · simp [hVal]
    have hTail : DirMtimeSound rest snaps := fun d' hd' => hSound d' (List.Mem.tail d hd')
    rw [hHead, ih hTail]

/-- Theorem 3 (Batched `StartupProgress` accounting):
    Accumulating `scannedEntries` in thread-local batches of size `batchSize` with a final flush
    produces the exact same total count as incrementing by 1 per entry. -/
def batchAccum (batchSize : Nat) (n : Nat) : Nat :=
  let rec go (remaining : Nat) (buf : Nat) (acc : Nat) : Nat :=
    match remaining with
    | 0 => acc + buf
    | r + 1 =>
        let buf' := buf + 1
        if buf' ≥ batchSize then
          go r 0 (acc + buf')
        else
          go r buf' acc
  go n 0 0

theorem batchAccum_go_eq (batchSize r buf acc : Nat) :
    batchAccum.go batchSize r buf acc = acc + buf + r := by
  induction r generalizing buf acc with
  | zero => simp [batchAccum.go]
  | succ r ih =>
    simp only [batchAccum.go]
    by_cases h : buf + 1 ≥ batchSize
    · simp only [h, ↓reduceIte]
      rw [ih 0 (acc + (buf + 1))]
      omega
    · simp only [h, ↓reduceIte]
      rw [ih (buf + 1) acc]
      omega

theorem batchProgress_eq_exact (batchSize n : Nat) :
    batchAccum batchSize n = n := by
  unfold batchAccum
  rw [batchAccum_go_eq]
  omega

end CacheReader.IncrementalIndex
