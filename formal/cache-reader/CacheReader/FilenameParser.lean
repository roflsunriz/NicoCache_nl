namespace CacheReader.FilenameParser

/-- ASCII lowercase letter `[a-z]`. -/
def isAsciiLower (c : Char) : Bool :=
  'a' ≤ c && c ≤ 'z'

/-- ASCII digit `[0-9]`. -/
def isAsciiDigit (c : Char) : Bool :=
  '0' ≤ c && c ≤ '9'

/-- Supported cache file extensions matching `CACHE_FILE_PATTERN` and `DMC_CACHE_FILE_PATTERN`. -/
inductive CacheExt where
  | flv
  | swf
  | mp4
  | hls
  deriving DecidableEq, Repr

/-- Exact suffix check for the 4 cache extensions. -/
def endsWithExt (cs : List Char) : Option CacheExt :=
  match cs.reverse with
  | 'v' :: 'l' :: 'f' :: '.' :: _ => some .flv
  | 'f' :: 'w' :: 's' :: '.' :: _ => some .swf
  | '4' :: 'p' :: 'm' :: '.' :: _ => some .mp4
  | 's' :: 'l' :: 'h' :: '.' :: _ => some .hls
  | _ => none

/-- Classic format only accepts `.flv`, `.swf`, `.mp4`. -/
def isClassicExt : CacheExt → Bool
  | .flv | .swf | .mp4 => true
  | .hls => false

/-- DMC/Domand format only accepts `.flv`, `.mp4`, `.hls`. -/
def isDmcExt : CacheExt → Bool
  | .flv | .mp4 | .hls => true
  | .swf => false

/-- Abstract parsed video descriptor payload. -/
structure ParsedCache where
  isDmc : Bool
  idPrefix : List Char
  isLow : Bool
  ext : CacheExt
  deriving DecidableEq, Repr

/-- Reference Classic specification: requires a valid Classic extension and `smid` prefix. -/
def parseClassicRef (cs : List Char) : Option ParsedCache :=
  match endsWithExt cs with
  | none => none
  | some ext =>
      if !isClassicExt ext then
        none
      else
        match cs with
        | c1 :: c2 :: d1 :: rest =>
            if isAsciiLower c1 && isAsciiLower c2 && isAsciiDigit d1 then
              -- Classic files do not contain '[' right after smid/low
              let digits := rest.takeWhile isAsciiDigit
              let afterDigits := rest.dropWhile isAsciiDigit
              if digits.length < 9 then
                match afterDigits with
                | 'l' :: 'o' :: 'w' :: tail =>
                    if tail.head? == some '.' || tail.head? == some '_' then
                      some { isDmc := false, idPrefix := c1 :: c2 :: d1 :: digits, isLow := true, ext := ext }
                    else none
                | tail =>
                    if tail.head? == some '.' || tail.head? == some '_' then
                      some { isDmc := false, idPrefix := c1 :: c2 :: d1 :: digits, isLow := false, ext := ext }
                    else none
              else none
            else none
        | _ => none

/-- Reference DMC specification: requires a valid DMC extension, `smid` prefix, and `[...]` block. -/
def parseDmcRef (cs : List Char) : Option ParsedCache :=
  match endsWithExt cs with
  | none => none
  | some ext =>
      if !isDmcExt ext then
        none
      else
        match cs with
        | c1 :: c2 :: d1 :: rest =>
            if isAsciiLower c1 && isAsciiLower c2 && isAsciiDigit d1 then
              let digits := rest.takeWhile isAsciiDigit
              let afterDigits := rest.dropWhile isAsciiDigit
              if digits.length < 9 then
                match afterDigits with
                | 'l' :: 'o' :: 'w' :: '[' :: _ =>
                    some { isDmc := true, idPrefix := c1 :: c2 :: d1 :: digits, isLow := true, ext := ext }
                | 'k' :: 'u' :: 'l' :: 'o' :: 'w' :: '[' :: _ =>
                    some { isDmc := true, idPrefix := c1 :: c2 :: d1 :: digits, isLow := false, ext := ext }
                | '[' :: _ =>
                    some { isDmc := true, idPrefix := c1 :: c2 :: d1 :: digits, isLow := false, ext := ext }
                | _ => none
              else none
            else none
        | _ => none

/-- Reference two-pass parser: tries Classic first, then DMC (mirrors `CacheManager.getVideoDescriptorFromFilename`). -/
def parseFilenameRef (cs : List Char) : Option ParsedCache :=
  match parseClassicRef cs with
  | some v => some v
  | none => parseDmcRef cs

/-- Optimized single-pass parser: validates extension once, parses `[a-z]{2}[0-9]{1,9}` once,
    then dispatches on the next character (`[` vs `.`/`_`) with zero backtracking. -/
def parseFilenameFast (cs : List Char) : Option ParsedCache :=
  match endsWithExt cs with
  | none => none
  | some ext =>
      match cs with
      | c1 :: c2 :: d1 :: rest =>
          if isAsciiLower c1 && isAsciiLower c2 && isAsciiDigit d1 then
            let digits := rest.takeWhile isAsciiDigit
            let afterDigits := rest.dropWhile isAsciiDigit
            if digits.length < 9 then
              match afterDigits with
              | 'l' :: 'o' :: 'w' :: '[' :: _ =>
                  if isDmcExt ext then
                    some { isDmc := true, idPrefix := c1 :: c2 :: d1 :: digits, isLow := true, ext := ext }
                  else none
              | 'l' :: 'o' :: 'w' :: tail =>
                  if isClassicExt ext && (tail.head? == some '.' || tail.head? == some '_') then
                    some { isDmc := false, idPrefix := c1 :: c2 :: d1 :: digits, isLow := true, ext := ext }
                  else none
              | 'k' :: 'u' :: 'l' :: 'o' :: 'w' :: '[' :: _ =>
                  if isDmcExt ext then
                    some { isDmc := true, idPrefix := c1 :: c2 :: d1 :: digits, isLow := false, ext := ext }
                  else none
              | '[' :: _ =>
                  if isDmcExt ext then
                    some { isDmc := true, idPrefix := c1 :: c2 :: d1 :: digits, isLow := false, ext := ext }
                  else none
              | tail =>
                  if isClassicExt ext && (tail.head? == some '.' || tail.head? == some '_') then
                    some { isDmc := false, idPrefix := c1 :: c2 :: d1 :: digits, isLow := false, ext := ext }
                  else none
            else none
          else none
      | _ => none

/-- Soundness of extension prefilter: if `endsWithExt cs = none`, `parseFilenameRef cs = none`. -/
theorem extension_prefilter_sound (cs : List Char) (h : endsWithExt cs = none) :
    parseFilenameRef cs = none := by
  simp [parseFilenameRef, parseClassicRef, parseDmcRef, h]

/-- Exact equivalence between the optimized single-pass parser and the two-pass reference parser. -/
theorem parseFilenameFast_eq_ref (cs : List Char) :
    parseFilenameFast cs = parseFilenameRef cs := by
  unfold parseFilenameFast parseFilenameRef parseClassicRef parseDmcRef
  cases hExt : endsWithExt cs with
  | none => rfl
  | some ext =>
    cases cs with
    | nil => cases ext <;> rfl
    | cons c1 t1 =>
      cases t1 with
      | nil => cases ext <;> rfl
      | cons c2 t2 =>
        cases t2 with
        | nil => cases ext <;> rfl
        | cons d1 rest =>
          by_cases hId : (isAsciiLower c1 && isAsciiLower c2 && isAsciiDigit d1) = true
          · simp only [hId, ↓reduceIte]
            by_cases hLen : (rest.takeWhile isAsciiDigit).length < 9
            · simp only [hLen, ↓reduceIte]
              generalize rest.dropWhile isAsciiDigit = afterDigits
              cases ext <;> (
                rcases afterDigits with _ | ⟨a1, t3⟩
                · rfl
                · by_cases ha1l : a1 = 'l'
                  · subst ha1l
                    rcases t3 with _ | ⟨a2, t4⟩
                    · rfl
                    · by_cases ha2o : a2 = 'o'
                      · subst ha2o
                        rcases t4 with _ | ⟨a3, t5⟩
                        · rfl
                        · by_cases ha3w : a3 = 'w'
                          · subst ha3w
                            rcases t5 with _ | ⟨a4, t6⟩
                            · rfl
                            · by_cases ha4b : a4 = '['
                              · subst ha4b; rfl
                              · simp [isClassicExt, isDmcExt, ha4b]; try (split <;> rfl)
                          · simp [isClassicExt, isDmcExt, ha3w]
                      · simp [isClassicExt, isDmcExt, ha2o]
                  · by_cases ha1k : a1 = 'k'
                    · subst ha1k
                      rcases t3 with _ | ⟨a2, t4⟩
                      · rfl
                      · by_cases ha2u : a2 = 'u'
                        · subst ha2u
                          rcases t4 with _ | ⟨a3, t5⟩
                          · rfl
                          · by_cases ha3l : a3 = 'l'
                            · subst ha3l
                              rcases t5 with _ | ⟨a4, t6⟩
                              · rfl
                              · by_cases ha4o : a4 = 'o'
                                · subst ha4o
                                  rcases t6 with _ | ⟨a5, t7⟩
                                  · rfl
                                  · by_cases ha5w : a5 = 'w'
                                    · subst ha5w
                                      rcases t7 with _ | ⟨a6, t8⟩
                                      · rfl
                                      · by_cases ha6b : a6 = '['
                                        · subst ha6b; rfl
                                        · simp [isClassicExt, isDmcExt, ha6b]
                                    · simp [isClassicExt, isDmcExt, ha5w]
                                · simp [isClassicExt, isDmcExt, ha4o]
                            · simp [isClassicExt, isDmcExt, ha3l]
                        · simp [isClassicExt, isDmcExt, ha2u]
                    · by_cases ha1b : a1 = '['
                      · subst ha1b; rfl
                      · simp [isClassicExt, isDmcExt, ha1l, ha1k, ha1b]; try (split <;> rfl)
              )
            · simp only [hLen, ↓reduceIte]
              cases ext <;> rfl
          · simp only [hId, Bool.false_eq_true, ↓reduceIte]
            cases ext <;> rfl

/-- Substring predicate: `needle` appears contiguously inside `haystack`. -/
def containsSublist (needle haystack : List Char) : Bool :=
  if needle.isPrefixOf haystack then true
  else
    match haystack with
    | [] => false
    | _ :: ts => containsSublist needle ts

/-- Any filename whose `afterDigits` begins with `"kulow"` satisfies `containsSublist "kulow".toList`. -/
theorem containsSublist_of_prefix (needle xs : List Char) (h : needle.isPrefixOf xs = true) :
    containsSublist needle xs = true := by
  unfold containsSublist
  simp [h]

theorem containsSublist_cons (needle : List Char) (c : Char) (xs : List Char)
    (h : containsSublist needle xs = true) :
    containsSublist needle (c :: xs) = true := by
  unfold containsSublist
  by_cases hp : needle.isPrefixOf (c :: xs) = true
  · simp [hp]
  · simp [hp, h]

theorem containsSublist_append_left (needle pfx sfx : List Char)
    (h : containsSublist needle sfx = true) :
    containsSublist needle (pfx ++ sfx) = true := by
  induction pfx with
  | nil => exact h
  | cons c cs ih => exact containsSublist_cons needle c (cs ++ sfx) ih

/-- Soundness of the `kulow` prefilter: if `containsSublist "kulow".toList cs = false`,
    then `cs` cannot be a `kulow` file (so `fixKuLow` can be skipped in O(L) without regex). -/
theorem kulow_prefilter_sound (pfx rest : List Char)
    (hNoKulow : containsSublist ['k', 'u', 'l', 'o', 'w'] (pfx ++ ('k' :: 'u' :: 'l' :: 'o' :: 'w' :: rest)) = false) :
    False := by
  have h1 : containsSublist ['k', 'u', 'l', 'o', 'w'] ('k' :: 'u' :: 'l' :: 'o' :: 'w' :: rest) = true := by
    apply containsSublist_of_prefix
    rfl
  have h2 := containsSublist_append_left ['k', 'u', 'l', 'o', 'w'] pfx ('k' :: 'u' :: 'l' :: 'o' :: 'w' :: rest) h1
  rw [h2] at hNoKulow
  cases hNoKulow

end CacheReader.FilenameParser
