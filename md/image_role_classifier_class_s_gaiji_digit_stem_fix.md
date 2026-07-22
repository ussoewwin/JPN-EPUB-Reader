# ImageRoleClassifier — Suffix-less `class_s*` Gaiji (Digit Stem) Fix

## Scope

This document explains the native vertical-renderer fix for
**publisher token images** (`<img>` used as inline “gaiji” / glyph
substitutes) that were misclassified as **block illustrations**.

No book titles, imprint names, or other proper nouns are used below.
Examples use generic EPUB markup and CSS class patterns only.

---

## 1. What was wrong

### 1.1 Symptom

In the native vertical path (`VerticalLayoutEngine` +
`ImageRoleClassifier`), some body images that should appear as
**one-em inline glyphs** inside the text column were laid out as
**large centered block images** (half-page / full-page style): tinted
band, image alone in the middle of the screen, surrounding prose
pushed away.

A typical failure markup looked like this (generic):

```html
<p>…prefix…
  <ruby>
    <rb><img src="token.jpg" alt="" class="class_s9GY"/></rb>
    <rt>…reading…</rt>
  </ruby>
…suffix…</p>
```

with CSS of the form:

```css
.class_s9GY {
  width: 1em;
  height: 1em;
  max-height: 100%;
}
```

and a small square bitmap (commonly **128×128** pixels).

### 1.2 Same pattern, different class token → different result

Two spine volumes of the **same fiction series shape** can ship the
same visual role with **different opaque class stems**:

| Class token (example) | CSS | Pixel size | Expected role | Before this fix |
|-----------------------|-----|------------|---------------|-----------------|
| `class_s3T` | `width/height: 1em` | 128×128 | Inline gaiji | Correct (GAIJI) |
| `class_s9GY` | `width/height: 1em` | 128×128 | Inline gaiji | Wrong (HALFPAGE / FULLPAGE) |
| `class_s2K7` | `width/height: 1em` | 128×128 | Inline gaiji | Correct after v1.16 only |

So the bug was **not** “ruby is broken” or “1em CSS is ignored”. The
pipeline already treated ruby-embedded images as in-flow
(`inlineInText`). The failure was **role classification** for some
suffix-less `class_s*` stems.

### 1.3 What the user sees

- Wrong: a single token glyph (letter-like bitmap) blown up as an
  illustration plate.
- Right: the same bitmap drawn at **em-box size** in the vertical
  column, with ruby reading beside it when present.

---

## 2. Root cause

### 2.1 How roles are decided

`VerticalLayoutEngine` does not hard-code “small image = gaiji”.
It calls `ImageRoleClassifier.classify(...)` with:

- `cssClass` on the `<img>`
- optional wrapper class on a parent `<div>`
- `inlineInText` (text buffer non-empty, or inside `<rb>`)
- decoded pixel dimensions
- previous / next `ContentNode`s

Scores accumulate for **GAIJI**, **FULLPAGE**, and **HALFPAGE**. The
highest wins (see `ScoreBoard.resolve()`).

### 2.2 Explicit gaiji vs dimension penalty

When a class is recognized as **explicit gaiji**, the classifier:

1. Adds a large gaiji score (`+100`).
2. Sets `explicitGaiji = true`, which **skips** the anti-gaiji
   dimension penalty in `scoreDimensions`.

When it is **not** explicit gaiji, and the short side is `>= 128`
(or area is large), `scoreDimensions` applies:

```text
addGaiji(-120)
```

A 128×128 token image without an explicit-gaiji class therefore
receives a strong **negative** gaiji score. Flow-context bonuses
(`+40` when `inlineInText` / sandwiched) are not enough to overcome
`-120` plus half/full nudges, so the role resolves to **HALFPAGE**
(or FULLPAGE if other signals stack).

### 2.3 The whitelist was too narrow

Before this fix, “explicit gaiji” for opaque `class_s*` tokens was
limited to:

```text
^class_s3[a-z0-9]+$     (e.g. class_s3T)
^class_s2k[a-z0-9]+$    (e.g. class_s2K7; added in v1.16)
class_s3x / class_s3x-*
```

plus the literal `gaiji` / `gaiji-*` names.

**`class_s9GY` matched none of those.** It fell through to the 128px
penalty path even though:

- CSS says `1em × 1em` (glyph substitute),
- markup is often inside `<ruby><rb>`,
- the bitmap is a small square token, not a plate.

### 2.4 Intended EPUB convention (generic)

Across many vertical-fiction EPUBs that use opaque `class_s*` names:

| Pattern | Typical meaning |
|---------|-----------------|
| `class_s` + alphanumeric, **no** `-N` suffix, stem contains a **digit** | Inline token / gaiji (`class_s3T`, `class_s9GY`, `class_s2K7`) |
| `class_s` + stem + **`-0` / `-1`** | Wrapper / illustration pair (`class_s2A3-0` + `class_s2A3-1`) |
| `class_s` + letters **without** a digit (e.g. `class_sH`) | Often full-bleed / page image (`width: 100%`), **not** gaiji |

Whitelisting only `s3*` and `s2k*` encoded two accidental stems, not
the convention. Each new stem (`s9GY`, …) would need another one-off
regex — the same failure mode that forced the v1.16 `class_s2K*`
patch.

### 2.5 Failure chain (summary)

```
<img class="class_s9GY" …>   (128×128, CSS 1em, often in <rb>)
        │
        ▼
tokenize → "class_s9gy"
        │
        ▼
explicit gaiji regex?  →  NO  (not s3*, not s2k*)
        │
        ▼
scoreDimensions: short >= 128 → addGaiji(-120)
        │
        ▼
resolve → HALFPAGE / FULLPAGE
        │
        ▼
VerticalLayoutEngine lays out a centered block illustration
```

---

## 3. Files changed

Only the classifier file was changed for this fix. Changelog / this
doc record the change for humans.

```
app/src/main/java/com/jpnepub/reader/vrender/ImageRoleClassifier.kt
md/changelog.md
md/image_role_classifier_class_s_gaiji_digit_stem_fix.md
```

No changes were required in `ContentExtractor` / `VerticalLayoutEngine`
for this incident: ruby in-flow and score wiring were already correct;
only the explicit-gaiji class rule was wrong.

---

## 4. Modified code (full file after the fix)

Path:
`app/src/main/java/com/jpnepub/reader/vrender/ImageRoleClassifier.kt`

```kotlin
package com.jpnepub.reader.vrender

/**
 * EPUB 内 <img> の用途を推定する。
 *
 * 単一の class 名ホワイトリストではなく、複数の弱い手がかりをスコアリングして
 * 外字 (GAIJI) / 全面挿絵 (FULLPAGE) / 半面挿絵 (HALFPAGE) / 非表示 (SKIP) を決める。
 *
 * 手がかりの例:
 *  - EPUB CSS の慣習 class (gaiji, pagefit, inline, class_s3T / class_s9GY / class_s2K7, class_sN-* 等)
 *  - 直近の親 [div] の class (class_sN-0 ラッパー + class_sN-1 画像 等)
 *  - 本文テキストに挟まれたインライン配置か
 *  - ピクセル寸法・アスペクト比・面積
 */
internal object ImageRoleClassifier {

    enum class Role { SKIP, GAIJI, FULLPAGE, HALFPAGE }

    data class Input(
        val cssClass: String,
        val wrapperClass: String = "",
        val inlineInText: Boolean = false,
        val dims: Pair<Int, Int>?,
        val prevNode: ContentNode?,
        val nextNode: ContentNode?,
    )

    private val CLASS_S_SUFFIX_RE = Regex("^class_s([a-z0-9]+)-(\\d+)$")
    /**
     * 外字 img: suffix 無しの `class_s*` で stem に数字を含むもの
     * （例: class_s3T, class_s9GY, class_s2K7）。
     * 挿絵は hyphen + 数字 suffix（class_s2A3-1）。
     * 数字無しの class_sH 等は全幅挿絵用なので除外（lookahead `(?=.*\\d)`）。
     */
    private val CLASS_S_GAIJI_IMG_RE = Regex("^class_s(?=.*\\d)[a-z0-9]+$")

    fun classify(input: Input): Role {
        val tokens = tokenize(input.cssClass)
        val wrapperTokens = tokenize(input.wrapperClass)

        if (isTracking(tokens, wrapperTokens, input.dims)) {
            return Role.SKIP
        }

        val scores = ScoreBoard()
        val explicitGaiji = scoreExplicitClasses(tokens, input.dims, scores)
        scoreWrapperPair(wrapperTokens, tokens, input.dims, scores)
        scoreFlowContext(input, scores)
        scoreDimensions(input.dims, scores, explicitGaiji)
        return scores.resolve()
    }

    private class ScoreBoard {
        var gaiji = 0
        var full = 0
        var half = 0

        fun addGaiji(n: Int) {
            gaiji += n
        }

        fun addFull(n: Int) {
            full += n
        }

        fun addHalf(n: Int) {
            half += n
        }

        fun resolve(): Role = when {
            full >= gaiji && full >= half && full > 0 -> Role.FULLPAGE
            gaiji > half && gaiji > 0 -> Role.GAIJI
            else -> Role.HALFPAGE
        }
    }

    private fun tokenize(cssClass: String): List<String> =
        cssClass.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun isTracking(
        tokens: List<String>,
        wrapperTokens: List<String>,
        dims: Pair<Int, Int>?,
    ): Boolean {
        if (tokens.any { it.startsWith("class_sh-") || it.startsWith("class_s28-") }) {
            return true
        }
        if (wrapperTokens.any { it.startsWith("class_sh-") || it.startsWith("class_s28-") }) {
            return true
        }
        if (dims != null && dims.first <= 2 && dims.second <= 2) {
            return true
        }
        return false
    }

    private fun scoreExplicitClasses(
        tokens: List<String>,
        dims: Pair<Int, Int>?,
        scores: ScoreBoard,
    ): Boolean {
        if (tokens.any { it == "gaiji" || it.startsWith("gaiji-") }) {
            scores.addGaiji(100)
        }
        val explicitGaijiClass = tokens.any {
            CLASS_S_GAIJI_IMG_RE.matches(it) ||
                it == "class_s3x" ||
                it.startsWith("class_s3x-")
        }
        if (explicitGaijiClass) {
            scores.addGaiji(100)
        }
        if (tokens.any { it == "class_s1w" || it.startsWith("class_s1w-") }) {
            scores.addHalf(75)
            scores.addGaiji(-60)
        }
        if (tokens.any { it.startsWith("class_sn-") }) {
            scores.addFull(95)
        }
        tokens.forEach { token ->
            val pair = parseClassSPair(token) ?: return@forEach
            if (pair.second != 1 || isTrackingStem(pair.first)) return@forEach
            when (pair.first) {
                "n" -> scores.addFull(90)
                "3x", "1w" -> Unit
                else -> {
                    val short = dims?.let { minOf(it.first, it.second) }
                    when {
                        short != null && short >= 500 -> scores.addFull(55)
                        short != null && short >= 280 -> scores.addFull(35)
                        short != null && short >= 120 -> scores.addHalf(25)
                        else -> scores.addHalf(12)
                    }
                }
            }
        }
        if (tokens.any {
                it == "fit" || it == "cover" || it == "full" ||
                    it.startsWith("pagefit") || it.startsWith("page80") ||
                    it.startsWith("page-") || it == "fullpage" || it == "full-page"
            }
        ) {
            scores.addFull(100)
        }
        if (tokens.any { it == "inline" || it.startsWith("inline_") || it.startsWith("inline-") }) {
            scores.addHalf(85)
        }
        return explicitGaijiClass || tokens.any { it == "gaiji" || it.startsWith("gaiji-") }
    }

    private fun scoreWrapperPair(
        wrapperTokens: List<String>,
        imgTokens: List<String>,
        dims: Pair<Int, Int>?,
        scores: ScoreBoard,
    ) {
        val wrapperPair = wrapperTokens.firstNotNullOfOrNull { parseClassSPair(it) } ?: return
        val imgPair = imgTokens.firstNotNullOfOrNull { parseClassSPair(it) } ?: return
        if (wrapperPair.first != imgPair.first) return
        if (wrapperPair.second != 0 || imgPair.second != 1) return

        when {
            isTrackingStem(wrapperPair.first) -> { /* SKIP は上流で処理済み */ }
            wrapperPair.first == "n" -> scores.addFull(90)
            dims != null && minOf(dims.first, dims.second) >= 400 -> scores.addFull(70)
            dims != null && minOf(dims.first, dims.second) >= 200 -> scores.addHalf(40)
            else -> scores.addHalf(25)
        }
    }

    private fun scoreFlowContext(
        input: Input,
        scores: ScoreBoard,
    ) {
        val sandwiched = input.prevNode is ContentNode.TextRun &&
            input.nextNode is ContentNode.TextRun
        if (input.inlineInText || sandwiched) {
            scores.addGaiji(40)
            scores.addFull(-25)
        }

        val blockStandalone = input.prevNode is ContentNode.ParaBreak ||
            input.prevNode is ContentNode.LineBreak ||
            input.prevNode is ContentNode.PageBreak ||
            input.prevNode == null
        val littleAfter = input.nextNode is ContentNode.TextRun &&
            (input.nextNode as ContentNode.TextRun).text.length <= 8
        if (blockStandalone && (input.nextNode == null || littleAfter || input.nextNode is ContentNode.ParaBreak)) {
            scores.addFull(15)
            scores.addHalf(10)
        }
    }

    private fun scoreDimensions(
        dims: Pair<Int, Int>?,
        scores: ScoreBoard,
        explicitGaiji: Boolean,
    ) {
        if (dims == null) return
        val (iw, ih) = dims
        if (iw <= 0 || ih <= 0) return

        val short = minOf(iw, ih)
        val long = maxOf(iw, ih)
        val area = iw.toLong() * ih

        when {
            short <= 64 && area <= 96L * 96 -> scores.addGaiji(30)
            short >= 900 -> scores.addFull(45)
            short >= 600 -> scores.addFull(35)
            short >= 400 -> scores.addFull(20)
            short >= 250 -> {
                scores.addHalf(20)
                scores.addFull(10)
            }
            else -> scores.addHalf(10)
        }

        if (long > 0) {
            val aspect = short.toFloat() / long.toFloat()
            if (aspect in 0.52f..0.88f && short >= 280) {
                scores.addFull(18)
            }
        }

        if (!explicitGaiji) {
            if (short >= 128 || area >= 32_000L) {
                scores.addGaiji(-120)
            } else if (short >= 96 || area >= 12_000L) {
                scores.addGaiji(-60)
            }
        }
    }

    private fun parseClassSPair(token: String): Pair<String, Int>? {
        val m = CLASS_S_SUFFIX_RE.matchEntire(token) ?: return null
        val suffix = m.groupValues[2].toIntOrNull() ?: return null
        return m.groupValues[1] to suffix
    }

    private fun isTrackingStem(stem: String): Boolean =
        stem == "h" || stem == "28" || stem.startsWith("28")
}
```

### 4.1 Diff focus (what actually changed)

**Before (narrow whitelist):**

```kotlin
private val CLASS_S_GAIJI_IMG_RE = Regex("^class_s3[a-z0-9]+$")
private val CLASS_S2K_GAIJI_IMG_RE = Regex("^class_s2k[a-z0-9]+$")

val explicitGaijiClass = tokens.any {
    CLASS_S_GAIJI_IMG_RE.matches(it) ||
        CLASS_S2K_GAIJI_IMG_RE.matches(it) ||
        it == "class_s3x" ||
        it.startsWith("class_s3x-")
}
```

**After (digit-stem convention):**

```kotlin
private val CLASS_S_GAIJI_IMG_RE = Regex("^class_s(?=.*\\d)[a-z0-9]+$")

val explicitGaijiClass = tokens.any {
    CLASS_S_GAIJI_IMG_RE.matches(it) ||
        it == "class_s3x" ||
        it.startsWith("class_s3x-")
}
```

---

## 5. Meaning of the change

### 5.1 Regex `^class_s(?=.*\d)[a-z0-9]+$`

| Piece | Meaning |
|-------|---------|
| `^class_s` | Opaque EPUB token prefix used by many vertical-fiction stylesheets |
| `(?=.*\d)` | Positive lookahead: the stem must contain **at least one digit** |
| `[a-z0-9]+$` | Rest of the token is alphanumeric only — **no** `-N` suffix |

Tokens are lowercased in `tokenize()`, so `class_s9GY` and `class_s2K7`
are compared as `class_s9gy` / `class_s2k7`.

### 5.2 Match table (generic)

| Token | Matches? | Why |
|-------|----------|-----|
| `class_s3T` | Yes | Digit `3`, no hyphen suffix |
| `class_s9GY` | Yes | Digit `9`, no hyphen suffix |
| `class_s2K7` | Yes | Digits in stem; replaces the old dedicated `s2k` regex |
| `class_s2A3-1` | No | Hyphen + numeric suffix → illustration path via `CLASS_S_SUFFIX_RE` |
| `class_sH` | No | No digit → full-bleed / page image, not gaiji |
| `gaiji` | Via separate branch | Literal class name still scores `+100` |

### 5.3 Why the digit lookahead matters

Without `(?=.*\d)`, a bare `class_sH` (CSS often `width: 100%`) would
become “explicit gaiji”, skip the large-image gaiji penalty, and could
be laid out as an inline em glyph — wrong for page plates.

Requiring a digit keeps the common full-bleed stem out while covering
opaque token stems that happen to use different letter/digit mixes
(`s3T`, `s9GY`, `s2K7`, …) without listing each prefix forever.

### 5.4 Effect on scoring for the failure case

For `class_s9GY`, 128×128, `inlineInText = true` (ruby):

| Step | Before | After |
|------|--------|-------|
| Explicit gaiji | false | true (`+100`) |
| Dimension `addGaiji(-120)` | applied | skipped |
| Flow `addGaiji(+40)` | applied | applied |
| Resolve | HALFPAGE-dominated | **GAIJI** |

`VerticalLayoutEngine` then maps `Role.GAIJI` → `ImageClass.GAIJI` and
draws the bitmap in the em box on the text line.

### 5.5 What this fix deliberately does *not* do

- It does **not** hard-code series titles, imprint names, or per-book
  allowlists.
- It does **not** trust CSS `1em` alone (CSS is not yet an input to
  `ImageRoleClassifier`); class shape + dimensions + flow remain the
  signals.
- It does **not** treat every small JPEG as gaiji: hyphen-suffixed
  plate classes and large short-side dimensions still score toward
  HALF/FULL.

### 5.6 Relation to earlier releases

| Release | Related change |
|---------|----------------|
| v1.15 | Score-based `ImageRoleClassifier`; ruby `<rb>` → `inlineInText` |
| v1.16 | One-off `class_s2k*` explicit gaiji |
| This fix (Unreleased → next tag) | Generalize to digit-stem suffix-less `class_s*` |

This change **subsumes** the v1.16 `class_s2k*` special case: those
tokens already contain digits and match the new regex.

---

## 6. Verification checklist (agent / developer)

```
□ class_s9GY-like token (digit stem, no -N) → Role.GAIJI
□ class_s3T-like token still → Role.GAIJI
□ class_s2A3-1 + large dims / wrapper pair still → FULLPAGE or HALFPAGE
□ class_sH (no digit) not treated as explicit gaiji
□ No book / imprint names in this doc or in classifier comments beyond generic class examples
□ assembleDebug succeeds after editing ImageRoleClassifier.kt
```

---

## 7. Related files

| Path | Role |
|------|------|
| `app/.../vrender/ImageRoleClassifier.kt` | Role scoring (this fix) |
| `app/.../vrender/VerticalLayoutEngine.kt` | Consumes `Role` → layout class |
| `app/.../vrender/ContentExtractor.kt` | Sets `inlineInText` for ruby / mid-text imgs |
| `md/changelog.md` | Release notes (Unreleased entry) |
| `md/vertical_wavy_dash_double_rotation_fix.md` | Sibling deep-dive style for a different vertical bug |

---

(End of document.)
