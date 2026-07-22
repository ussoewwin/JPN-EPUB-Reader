# Vertical Wavy Dash / Dash Orientation — Detailed Technical Explanation

## Scope

This document explains the native Canvas vertical typesetting fix for
**wavy dashes, dashes, and similar punctuation** that appeared
**sideways (horizontal)** inside a vertical column.

No book titles, imprint names, or other proper nouns are used below.
Examples use generic commercial EPUB patterns only.

---

## 1. What was wrong

### 1.1 Symptom

In the native vertical renderer (`VerticalEpubView` + `VerticalLayoutEngine`),
characters such as:

| Code point | Glyph (typical) | Role in fiction EPUBs |
|------------|-----------------|------------------------|
| `U+FF5E` | `～` | Fullwidth tilde / scream elongation |
| `U+301C` | `〜` | Wave dash |
| `U+3030` | `〰` | Wavy dash |
| `U+2015` | `―` | Horizontal bar |
| `U+2500` | `─` | Box-drawing light horizontal |
| `U+2026` | `…` | Horizontal ellipsis |

sometimes rendered **edge-on as a horizontal stroke** in a vertical
column, instead of stacking as a **vertical** stroke / wave along the
reading direction.

A typical failure case was a scream line such as elongated `～～～`
inside dialogue: the waves lay flat left-to-right while surrounding
CJK characters ran top-to-bottom.

### 1.2 Why a single static rule was insufficient

Before this fix, `needsRotation(ch)` decided Canvas 90° rotation from a
**static code-point list only**. That ignored two independent facts that
vary **per EPUB**:

1. Whether the stylesheet already declares `text-orientation: sideways`
   / `upright` on a wrapper class.
2. Whether the active font’s OpenType **`vert`** feature already
   substitutes a vertical glyph for the same code point.

Both can combine with Canvas rotation into a **double rotation**, which
visually looks like the character is “still horizontal”.

---

## 2. Root cause

There are **two camps** of commercial vertical fiction EPUBs. The same
Unicode code point must be handled differently.

### 2.1 Camp A — plain `writing-mode: vertical-rl`

- Stylesheet sets vertical writing mode only.
- No `text-orientation: sideways` on the wrapper around the dash/tilde.
- The EPUB expects the **reader** to present `～` / `―` / `─` / `…` as
  vertical in the column.

**What the engine did:**

1. `Paint.fontFeatureSettings` always enabled `'vert' 1` (and related
   vertical features) for Japanese vertical text.
2. For listed code points, `needsRotation` returned `true` and
   `drawGlyphCore` applied **Canvas `rotate(90°)`**.

**Failure mode (Camp A):**

```
default horizontal glyph
        │
        ▼
 OpenType 'vert'  →  glyph already oriented for vertical text
        │
        ▼
 Canvas rotate 90°  →  glyph rotated again → looks horizontal again
```

That is **vert + Canvas double rotation**. Clearing `vert` only while
drawing the Canvas-rotated glyph restores a single, correct orientation.

### 2.2 Camp B — explicit `text-orientation: sideways` / `upright`

- Stylesheet maps some classes to
  `text-orientation: sideways` (or `upright`), often with
  `-webkit-` / `-epub-` prefixes.
- Markup wraps dashes / Latin runs in those classes.
- The stylesheet’s intent is already “this run is sideways/upright”.

**Failure mode (Camp B):**

```
stylesheet sideways (or font sideways glyph)
        │
        ▼
 Canvas rotate 90° again  →  double rotation → wrong facing
```

Here the correct policy is: **do not Canvas-rotate** when the nearest
ancestor class is in the book’s sideways/upright map.

### 2.3 Unified rule

| Camp | CSS signal | Canvas 90°? | OpenType `vert` while drawing |
|------|------------|-------------|-------------------------------|
| A | no sideways/upright on run | yes (static code-point list) | **off** for that draw |
| B | class maps to SIDEWAYS/UPRIGHT | **no** | left as usual (no extra Canvas spin) |

Branching is **per TextRun / per class**, not a hardcoded list of titles.

---

## 3. Files touched

| # | Path | Role |
|---|------|------|
| 1 | `app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt` | `TextOrientation` enum; `EpubBook.textOrientationClasses`; CSS scan |
| 2 | `app/src/main/java/com/jpnepub/reader/vrender/ContentNode.kt` | `TextRun.cssClass` |
| 3 | `app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt` | Element `classStack` → attach class to each `TextRun` |
| 4 | `app/src/main/java/com/jpnepub/reader/vrender/VerticalLayoutEngine.kt` | `needsRotation(ch, cssClass)` + book map |
| 5 | `app/src/main/java/com/jpnepub/reader/vrender/VerticalEpubView.kt` | Hold map; pass into engine; clear `vert` on rotated draw |
| 6 | `app/src/main/java/com/jpnepub/reader/ui/ReaderActivity.kt` | Pass `book.textOrientationClasses` into `setChapter` |

---

## 4. Added / changed code (full excerpts)

### 4.1 `EpubParser.kt` — book field + enum

```kotlin
    /**
     * CSS class -> text-orientation policy map, collected from every
     * stylesheet in the EPUB at parse time.
     *
     * Why this exists: commercial vertical-fiction EPUBs split into
     * two camps for the same dash/tilde/ellipsis characters.
     *   - Plain `writing-mode: vertical-rl`: the EPUB ships U+2015 /
     *     U+2500 / U+2026 / U+FF5E expecting them to be laid out
     *     vertically by the renderer, so the native engine must rotate
     *     them itself (and must clear OpenType `vert` while doing so).
     *   - Explicit `text-orientation: sideways` / `upright` on a wrapper
     *     class: the stylesheet declares "this run is sideways/upright",
     *     so an extra Canvas rotation would double-rotate the glyph and
     *     make a wavy dash face the wrong way.
     *
     * Looked up by [com.jpnepub.reader.vrender.VerticalLayoutEngine]
     * via [com.jpnepub.reader.vrender.ContentNode.TextRun.cssClass].
     */
    val textOrientationClasses: Map<String, TextOrientation> = emptyMap(),
)

/**
 * CSS `text-orientation` policy for a given class.
 *
 * - [DEFAULT]: no `text-orientation` declared. The renderer applies its
 *   own per-codepoint rotation rules (see `VerticalLayoutEngine.needsRotation`).
 * - [SIDEWAYS]: `text-orientation: sideways` (or `-webkit-text-orientation`).
 *   The font already lays the glyph horizontally; the renderer must NOT
 *   rotate it again.
 * - [UPRIGHT]: `text-orientation: upright`. The glyph is forced upright
 *   regardless of codepoint; the renderer must NOT rotate.
 */
enum class TextOrientation { DEFAULT, SIDEWAYS, UPRIGHT }
```

Wire-up at end of parse:

```kotlin
        val textOrientationClasses = collectTextOrientationClasses(resources)

        return EpubBook(
            title = title.ifEmpty { "無題" },
            author = author,
            language = language.ifEmpty { "ja" },
            spine = spine,
            toc = toc,
            resources = resources,
            isVertical = isVertical,
            isManga = isManga,
            mangaPages = mangaPages,
            textOrientationClasses = textOrientationClasses,
        )
```

### 4.2 `EpubParser.kt` — `collectTextOrientationClasses` (full)

```kotlin
    private fun collectTextOrientationClasses(
        resources: Map<String, ByteArray>,
    ): Map<String, TextOrientation> {
        val result = HashMap<String, TextOrientation>()

        // 1 つの宣言ブロックから class 名と orientation を抽出する正規表現。
        // セレクタ部 (カンマ区切り可) と ブロック本体を緩く捕捉する。
        // CssWhitespace と改行に寛容。
        val blockRe = Regex(
            """([^{}]*?)\{([^{}]*)\}""",
            RegexOption.DOT_MATCHES_ALL,
        )
        // セレクタから class 名を取り出す。`.class-1em30` 等のハイフン/数字含む。
        // `<font size="+1">` 等のタグセレクタは無視。
        val classSelRe = Regex("""\.([A-Za-z][A-Za-z0-9_\-]*)""")
        // text-orientation 値。ベンダプレフィックス付きを許す。
        val orientationRe = Regex(
            """(?:-webkit-|-epub-)?text-orientation\s*:\s*([a-z]+)""",
            RegexOption.IGNORE_CASE,
        )

        for ((path, data) in resources) {
            if (!path.endsWith(".css", ignoreCase = true)) continue
            val css = try {
                decodeWithDetection(data)
            } catch (_: Exception) {
                continue
            }
            for (blockMatch in blockRe.findAll(css)) {
                val selectorPart = blockMatch.groupValues[1]
                val bodyPart = blockMatch.groupValues[2]
                val orientationMatch = orientationRe.find(bodyPart) ?: continue
                val value = orientationMatch.groupValues[1].lowercase()
                val orientation = when (value) {
                    "sideways", "sideways-right", "sideways-left" -> TextOrientation.SIDEWAYS
                    "upright" -> TextOrientation.UPRIGHT
                    // `mixed`, `use-glyph-orientation`, `auto`, `initial` 等: DEFAULT
                    else -> continue
                }

                val classes = classSelRe.findAll(selectorPart)
                    .map { it.groupValues[1].lowercase() }
                    .toList()
                if (classes.isEmpty()) continue

                for (cls in classes) {
                    val existing = result[cls]
                    val merged = when (existing) {
                        null -> orientation
                        TextOrientation.DEFAULT -> orientation
                        // 既に SIDEWAYS/UPRIGHT が入っている場合:
                        //  sideways の方が出版者意図として強いことが多いので優先。
                        TextOrientation.SIDEWAYS -> TextOrientation.SIDEWAYS
                        TextOrientation.UPRIGHT ->
                            if (orientation == TextOrientation.SIDEWAYS) TextOrientation.SIDEWAYS
                            else TextOrientation.UPRIGHT
                    }
                    result[cls] = merged
                }
            }
        }
        return result
    }
```

### 4.3 `ContentNode.kt` — `TextRun.cssClass`

```kotlin
    /**
     * 通常の地の文。連続した文字列。
     *
     * [cssClass] は、このランを包含する直近の class 名（空白区切り複数可、lowercase）。
     * 親要素に class が無い場合は空文字。
     * なぜ載せるか: 商業 EPUB には `text-orientation: sideways` を指定した
     * class で `―` `─` `…` `〜` 等の約物を包むものがあり、その場合フォント側で
     * 既に横向きグリフが選ばれるため、本エンジンでの追加回転は二重回転になる。
     * VerticalLayoutEngine はこの class を見て、コードポイント単位の回転可否を
     * 決定する。
     */
    data class TextRun(val text: String, val cssClass: String = "") : ContentNode()
```

### 4.4 `ContentExtractor.kt` — class stack (core)

```kotlin
        // ---- text-orientation 伝播用 class スタック ----
        // 全要素 (block / inline 問わず) の class をスタックで保持し、
        // 現在テキストバッファに積もうとしている文字列が属する直近 class を
        // flushText 時に TextRun.cssClass として渡す。
        // 複数 class が並んだ場合は空白区切りで連結して保持する (lowercase)。
        // VerticalLayoutEngine 側はこの文字列を whitespace split して
        // EpubBook.textOrientationClasses と照合する。
        val classStack = ArrayDeque<String>()

        fun currentCssClass(): String =
            classStack.lastOrNull() ?: ""

        fun flushText() {
            if (textBuffer.isEmpty()) return
            val t = sanitizeExtractedText(textBuffer.toString())
            if (t.isNotBlank()) {
                nodes.add(ContentNode.TextRun(t, currentCssClass()))
            }
            textBuffer.clear()
        }
```

On every `START_TAG` (depth-aligned, including empty class):

```kotlin
                        // class 属性を全要素で記録。text-orientation の伝播に使うため、
                        // 直近祖先 class を TextRun.cssClass に渡す。
                        // (空 class も push して深さを要素ツリーと一致させることで
                        //  END_TAG 側の pop と 1:1 に対応させる)
                        val elemClass = if (skipDepth == 0) {
                            (parser.getAttributeValue(null, "class") ?: "").trim().lowercase()
                        } else ""
                        classStack.addLast(elemClass)
```

On every `END_TAG`:

```kotlin
                        // classStack は START_TAG で全要素 push しているので、
                        // END_TAG でも無条件で 1 つ pop して深さを一致させる。
                        if (classStack.isNotEmpty()) classStack.removeLast()
```

### 4.5 `VerticalLayoutEngine.kt` — constructor + `needsRotation` (full)

Constructor parameter:

```kotlin
    /**
     * CSS class -> text-orientation policy (EpubBook.textOrientationClasses を渡す)。
     *
     * TextRun.cssClass に含まれる class 名のいずれかが SIDEWAYS/UPRIGHT を
     * 持っていれば、該当文字は回転しない（フォントが既に横向き/正立グリフを
     * 返すため、これ以上回すと二重回転になる）。
     */
    private val textOrientationClasses: Map<String, TextOrientation> = emptyMap(),
```

Call site for body text (pattern):

```kotlin
                    val textCssClass = node.cssClass
                    // ...
                        val rotated = needsRotation(ch, textCssClass)
```

Full `needsRotation`:

```kotlin
    private fun needsRotation(ch: Char, cssClass: String): Boolean {
        // CSS class による上書きがあればそちらを優先する。
        if (cssClass.isNotEmpty() && textOrientationClasses.isNotEmpty()) {
            // class="sideways-run" のような単独 class も、class="foo bar" の
            // 複数 class も同列に扱うため whitespace で分割して照合する。
            val tokens = cssClass.split(Regex("\\s+")).filter { it.isNotEmpty() }
            for (token in tokens) {
                when (textOrientationClasses[token]) {
                    TextOrientation.SIDEWAYS, TextOrientation.UPRIGHT -> return false
                    else -> Unit
                }
            }
        }
        val code = ch.code
        // ASCII (スペースは回転不要)
        if (code in 0x21..0x7E) return true
        // 半角記号・半角カナ
        if (code in 0xFF61..0xFFDC) return true
        // Latin-1 Supplement の印字可能
        if (code in 0x00A1..0x00FF) return true
        // 縦書きで縦並びにしたい横書き前提の約物
        when (code) {
            0x2013, // – EN DASH
            0x2014, // — EM DASH
            0x2015, // ― HORIZONTAL BAR (ダッシュ)
            0x2025, // ‥ TWO DOT LEADER
            0x2026, // … HORIZONTAL ELLIPSIS (三点リーダ)
            0x2212, // − MINUS SIGN
            0x22EF, // ⋯ MIDLINE HORIZONTAL ELLIPSIS
            0x3030, // 〰 WAVY DASH
            0x301C, // 〜 WAVE DASH
            0xFF5E, // ～ FULLWIDTH TILDE
            0xFF0D, // － FULLWIDTH HYPHEN-MINUS
            0x2500, // ─ BOX DRAWINGS LIGHT HORIZONTAL
                    //   (一部の商業 EPUB で em dash 代わりに多用される)
            0x2501, // ━ BOX DRAWINGS HEAVY HORIZONTAL
            0x2010, // ‐ HYPHEN
            0x2011, // ‑ NON-BREAKING HYPHEN
            0x2012, // ‒ FIGURE DASH
            0x2043, // ⁃ HYPHEN BULLET
            0xFE58  // ﹘ SMALL EM DASH
            -> return true
        }
        return false
    }
```

### 4.6 `VerticalEpubView.kt` — map plumbing + `drawGlyphCore` (full rotated path)

Field + `setChapter` + `relayout` engine construction:

```kotlin
    private var textOrientationClasses: Map<String, com.jpnepub.reader.epub.TextOrientation> = emptyMap()

    fun setChapter(
        content: List<ContentNode>,
        imageResolver: (String) -> ByteArray?,
        startFromEnd: Boolean = false,
        targetAnchorId: String? = null,
        textOrientationClasses: Map<String, com.jpnepub.reader.epub.TextOrientation> = emptyMap(),
    ) {
        this.content = content
        this.imageResolver = imageResolver
        this.textOrientationClasses = textOrientationClasses
        this.pendingAnchorId = targetAnchorId?.takeIf { it.isNotEmpty() }
        this.pendingStartFromEndInternal = startFromEnd && pendingAnchorId == null
        imageSizeCache.clear()
        currentPage = 0
        relayout()
        invalidate()
    }

        val engine = VerticalLayoutEngine(
            pageW = w,
            pageH = h,
            paint = mainPaint,
            rubyPaint = rubyPaint,
            paddingLeft = paddingH,
            paddingTop = paddingV,
            paddingRight = paddingH,
            paddingBottom = paddingV,
            lineHeightRatio = lineHeightRatio,
            imageSizeResolver = { src -> resolveImageSize(src) },
            textOrientationClasses = textOrientationClasses,
        )
```

Full `drawGlyphCore` (Camp A vert clear is the critical addition):

```kotlin
    private fun drawGlyphCore(canvas: Canvas, g: PositionedGlyph, paint: Paint) {
        if (g.rotated) {
            // 縦書き中で 90度時計回り描画する文字。
            //
            // フォントメトリクスの em-box 中心 (ascent/descent の中点) を回転軸にすると、
            // "…" のようにインクがベースライン近辺に集中している字は、回転後にカラム中央から
            // 横に大きくズレる (ベースラインと em-box 中心の落差分ぶん左にシフト)。
            //
            // そこで、glyph の実際のインクバウンディングボックスを取り、その中心を回転軸にした
            // 上で、インク中心がカラム中央 (em-box 垂直中心) に来るように追加の縦シフトを当てる。
            // これで Latin の A も三点リーダ … も同じ論理で正しくカラム中央に乗る。
            //
            // 重要: paint には常時 'vert' 等の縦書き OpenType が載っている。
            // ～ ― ─ … 等は vert 置換で既に縦向きグリフになるフォントが多く、
            // その上から Canvas 90° を重ねると二重回転で再びヨコ向きに見える
            // （素の vertical-rl 商業 EPUB の波線・ダッシュが典型）。
            // Canvas 回転する文字では vert 系フィーチャを一時解除し、
            // 素の横書きグリフを 90° して縦向きにする。
            val savedFeatures = paint.fontFeatureSettings
            try {
                try { paint.fontFeatureSettings = null } catch (_: Throwable) { }
                paint.getTextBounds(g.text, 0, g.text.length, tmpInkBounds)
                val inkCenterY = g.y + (tmpInkBounds.top + tmpInkBounds.bottom) / 2f
                val fm = paint.fontMetrics
                val emCenterY = g.y + (fm.ascent + fm.descent) / 2f
                canvas.save()
                canvas.translate(0f, emCenterY - inkCenterY)
                canvas.rotate(90f, g.x, inkCenterY)
                canvas.drawText(g.text, g.x, g.y, paint)
                canvas.restore()
            } finally {
                try { paint.fontFeatureSettings = savedFeatures } catch (_: Throwable) { }
            }
        } else {
            val yShift = bracketYShift(g.text, paint)
            canvas.drawText(g.text, g.x, g.y + yShift, paint)
        }
    }
```

### 4.7 `ReaderActivity.kt` — pass book map

```kotlin
            binding.verticalView.setChapter(
                content = nodes,
                imageResolver = { path -> b.resources[path] },
                startFromEnd = startFromEnd,
                targetAnchorId = anchorId,
                textOrientationClasses = b.textOrientationClasses,
            )
```

---

## 5. Meaning of each piece

### 5.1 `textOrientationClasses` on `EpubBook`

**Meaning:** At parse time, build a dictionary
`css-class-name → SIDEWAYS | UPRIGHT` from every `.css` resource.

**Why:** Camp B cannot be detected from Unicode alone. The stylesheet is
the only portable signal that “this class already chose orientation”.

### 5.2 `TextOrientation` enum

**Meaning:** Three policies the layout engine understands.

| Value | Meaning for Canvas |
|-------|--------------------|
| `DEFAULT` | Not stored in the map; use code-point rules |
| `SIDEWAYS` | Do not Canvas-rotate |
| `UPRIGHT` | Do not Canvas-rotate |

### 5.3 `TextRun.cssClass` + `classStack`

**Meaning:** Each text run carries the **nearest ancestor** `class`
attribute (lowercase) so layout can look up the book map without
re-parsing CSS per character.

**Why:** `text-orientation` is almost never on the character itself; it
is on a wrapping `<span class="…">`. Without the class on the run, Camp B
detection is impossible.

Empty classes are still pushed so START/END tag depth stays 1:1.

### 5.4 `needsRotation(ch, cssClass)`

**Meaning:**

1. If any token in `cssClass` is SIDEWAYS/UPRIGHT in the book map →
   **false** (Camp B).
2. Else apply the static code-point list → **true/false** (Camp A /
   Latin / etc.).

**Why:** One function implements both camps without hardcoding titles.

### 5.5 Clearing `fontFeatureSettings` in `drawGlyphCore`

**Meaning:** For glyphs marked `rotated == true`, draw with **no**
`'vert'` / `'vkrn'` / … for that `drawText` call only, then restore.

**Why:** Camp A needs Canvas 90° on the **default horizontal outline**.
If `vert` already substituted a vertical outline, Canvas 90° flips it
back to horizontal. That was the Camp A scream-line failure.

`finally` restores features so non-rotated CJK continues to use `vert`.

### 5.6 `ReaderActivity` / `setChapter` plumbing

**Meaning:** The map lives on the book object and must travel
parse → activity → view → layout engine on every chapter load / relayout.

Without this pipe, `needsRotation` always sees an empty map and Camp B
regressions return.

---

## 6. Data flow (summary)

```
EPUB .css
   │  collectTextOrientationClasses()
   ▼
EpubBook.textOrientationClasses
   │  ReaderActivity.loadChapterNative
   ▼
VerticalEpubView.setChapter(... textOrientationClasses ...)
   │  relayout()
   ▼
VerticalLayoutEngine(textOrientationClasses)
   │  ContentExtractor → TextRun(text, cssClass)
   ▼
needsRotation(ch, cssClass)  →  PositionedGlyph.rotated
   │
   ▼
drawGlyphCore:
   rotated? → clear vert → Canvas 90° → restore vert
   else     → draw with vert as usual
```

---

## 7. Verification notes (generic)

| Check | Expected |
|-------|----------|
| Camp A EPUB, plain vertical CSS, `～` / `―` / `─` in body | Vertical stroke / wave along the column |
| Camp B EPUB, class with `text-orientation: sideways` wrapping dash | No extra Canvas spin; orientation matches stylesheet intent |
| Ordinary CJK (no rotation) | Unchanged; `vert` still applied |
| Rebuild | `assembleDebug` succeeds |

Do not hardcode title lists. New EPUBs are handled by CSS scan + code-point
list + vert-clear-on-rotate.

---

## 8. Related prior work

Same **“commercial EPUB layout assumptions differ; detect from the file,
do not hardcode titles”** pattern as gaiji / image-role classification
(`ImageRoleClassifier`). Orientation is the punctuation-side analogue.
