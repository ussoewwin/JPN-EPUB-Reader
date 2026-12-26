# Changelog

All notable changes to JPN-EPUB-Reader are documented in this file.
The project follows a loose `MAJOR.MINOR` numbering scheme with no
semantic-version guarantees yet.

## v1.20

### ReaderActivity — add bottom whole-book page slider with cross-chapter seeking

- **Feature:** Added a minimal bottom page slider overlay (`sliderBar`) toggled by tapping the bottom 15% of the screen, allowing forward/backward navigation across the entire book.
- **Behavior:**
  - **Whole-book seeking (text EPUBs):** Estimates per-spine content weight asynchronously on `Dispatchers.Default` (visible character count with `<rt>`, `<rp>`, `<script>`, `<style>`, tags, and whitespace stripped; `400` for image-only pages; `1` for empty spacers) to map a 0–1000 slider range across all chapters. Dragging within the current chapter updates `VerticalEpubView` live; dragging to another chapter shows the target chapter title, chapter number, and whole-book percentage live and loads that chapter at the target fractional page position on release (supported in both `VerticalEpubView` and `WebView`). Trailing empty spacer chapters are skipped when seeking to 100%.
  - **Manga EPUBs:** Seeks directly across the flat full-book page list on release.
  - **RTL support:** Mirrors `SeekBar` direction automatically when `rtlPageTurn` is enabled so page 1 starts on the right edge, matching vertical Japanese reading order.
  - **Touch handling:** Tapping outside (above) the slider overlay dismisses it without turning a page; toggling the main overlay bars and the slider bar are mutually exclusive.
- **UI:** Semi-transparent dark bottom overlay with centered chapter/page label, thin translucent track with coral-red progress/thumb drawables, and right-aligned percentage indicator.

### Files touched

```
app/src/main/java/com/jpnepub/reader/ui/ReaderActivity.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalEpubView.kt
app/src/main/res/layout/activity_reader.xml
app/src/main/res/drawable/page_slider_progress.xml
app/src/main/res/drawable/page_slider_thumb.xml
```

## v1.19

### EpubParser — prioritize OPF `properties="nav"` over NCX and preserve nested `navPoint` hierarchy

- **Symptom:** In some EPUB 2.0 books, opening the table of contents and tapping any entry jumped to the preceding section (off by one link), while sibling volumes worked properly.
- **Root cause:**
  1. `parseToc` scanned all XHTML spine items for `<nav epub:type="toc">` without checking whether the OPF manifest declared `properties="nav"`. In EPUB 2.0 books where an in-book TOC page happened to use `<nav epub:type="toc">` with off-by-one links, that broken page overrode the accurate `toc.ncx`.
  2. `parseNcxToc` tracked only a single flat `inNavPoint` state, dropping parent entries when `<navPoint>` elements were nested.
- **Fix:**
  - `parseOpf`: Detect the EPUB 3 Navigation Document (`properties` containing `nav`) from the OPF manifest.
  - `parseToc`: Prioritize TOC sources in spec order: (1) OPF `properties="nav"`, (2) EPUB 2 NCX (`application/x-dtbncx+xml`), and (3) fallback scan of `<nav epub:type="toc">` only when neither is present.
  - `parseNcxToc`: Rewrote using a stack so nested `<navPoint>` parent/child hierarchies are preserved intact.
  - `enrichTocEntryWithBodyHeading` / `attachSubheadingChildren`: Recursively preserve existing child hierarchies instead of overwriting them.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
```

## v1.18

### ImageRoleClassifier — suffix-less `class_s*` with digit (e.g. `class_s9GY`)

- **Symptom:** In some vertical-fiction EPUBs, publisher token images such as `class_s9GY` (128×128, CSS `width/height: 1em`, often inside `<ruby><rb>`) rendered as large centered block illustrations instead of inline 1em glyphs. Sibling volumes that used `class_s3T` for the same pattern were fine.
- **Root cause:** Explicit gaiji class matching was limited to `class_s3*` and `class_s2k*`. Other suffix-less stems with a digit (e.g. `class_s9GY`) fell through to the 128px dimension penalty (`addGaiji(-120)`), so the role resolved to HALFPAGE/FULLPAGE.
- **Fix:** Replaced the narrow `class_s3*` / `class_s2k*` regexes with one rule: suffix-less `class_s` + alphanumeric stem that contains at least one digit (`^class_s(?=.*\d)[a-z0-9]+$`). Hyphen-suffixed illustration classes (`class_s2A3-1`) and digit-free full-bleed classes (`class_sH`) stay outside that match.

### Files touched

```
app/src/main/java/com/jpnepub/reader/vrender/ImageRoleClassifier.kt
md/image_role_classifier_class_s_gaiji_digit_stem_fix.md
```

## v1.17

### Vertical typesetter — wavy dash / tilde double-rotation in tategaki

- **Symptom:** In some vertical-fiction EPUBs, full-width wavy dash / tilde glyphs (e.g. U+FF5E / U+301C) appeared oriented **horizontally** inside vertical columns, as if the dash ran across the line instead of down it.
- **Root cause (Camp A):** For plain `writing-mode: vertical-rl` runs, OpenType `'vert'` already verticalizes those glyphs, and the Canvas path also rotated them 90°. The two rotations cancelled, so the ink looked horizontal again.
- **Root cause (Camp B):** Classes with CSS `text-orientation: sideways` / `upright` must **not** get an extra Canvas rotate (that would double-rotate). Hard-coding publisher/book lists is forbidden; orientation must come from CSS class scan.
- **Fix:**
  - `EpubParser` collects CSS classes that set `text-orientation: sideways` / `upright` into `EpubBook.textOrientationClasses`.
  - `ContentExtractor` attaches the nearest element `class` onto each `TextRun`.
  - `VerticalLayoutEngine.needsRotation(ch, cssClass)` skips Canvas rotate for SIDEWAYS/UPRIGHT classes; otherwise uses the static codepoint set for dashes/tildes/etc.
  - `VerticalEpubView.drawGlyphCore`: when Canvas-rotating, temporarily clears `fontFeatureSettings` so `'vert'` does not also verticalize the same glyph (Camp A).

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
app/src/main/java/com/jpnepub/reader/ui/ReaderActivity.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentNode.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalEpubView.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalLayoutEngine.kt
md/vertical_wavy_dash_double_rotation_fix.md
.gitignore
```

## v1.16

### ImageRoleClassifier — `class_s2K*` inline gaiji

- **Symptom:** In some vertical-fiction EPUBs, publisher token images marked with `class_s2K*` (for example `class_s2K7`, often inside `<ruby><rb>`) appeared as large centered illustrations on a tinted block instead of 1em inline glyphs in the text column.
- **Root cause:** `ImageRoleClassifier` treated only `class_s3*` / `class_s3x*` as explicit gaiji classes. `class_s2K*` images were scored as block illustrations (128px penalty), so `VerticalLayoutEngine` laid them out as HALFPAGE/FULLPAGE centered images despite CSS `height: 1em; width: 1em`.
- **Fix:** Added `CLASS_S2K_GAIJI_IMG_RE` (`^class_s2k[a-z0-9]+$`, classes are lowercased during tokenization) to the explicit gaiji class check in `scoreExplicitClasses()`.

### Files touched

```
app/src/main/java/com/jpnepub/reader/vrender/ImageRoleClassifier.kt
```

## v1.15

### Vertical renderer — inline gaiji vs illustration classification

- **Summary:** Replaced hard-coded gaiji class whitelists with a score-based `ImageRoleClassifier` so small publisher token images (Fujimi `class_s3*` / `class_s3x*`) render as inline em-box gaiji instead of centered half-page illustrations. `ContentExtractor` now treats images inside `<ruby><rb>` as in-flow text so ruby-embedded symbols (e.g. element abbreviations) stay on the line with surrounding prose.

## v1.14

### EpubParser — skip manga detection for text chapters with inline images

- **Summary:** Some vertical-fiction EPUBs place body text and inline illustrations in the same spine XHTML. `extractMangaPages()` treated any spine item with `<img>` or SVG `<image>` as a manga page, so prose chapters with art were counted toward the manga ratio. When more than 80% of spine items matched, `detectManga()` set `isManga=true` and `ReaderActivity` opened the book in `MangaView`, showing images only and hiding the text WebView.
- **Root cause:** Manga page extraction did not distinguish image-only spine pages from text-plus-illustration chapters (the same idea as `EpubRenderer.isImageOnlyPage`: an image in `<body>` but stripped text under 50 characters).
- **Fix:** Added `isImageOnlySpinePage()` and gated `extractMangaPages()` so only image-only spine items contribute image paths to manga detection.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
```

## v1.13

### TOC — chapter links from in-book TOC pages

- **Summary:** Some EPUBs (especially **sparse-nav reprints** that list only cover, in-book TOC, and colophon in `nav` / NCX) expose real chapter titles as cross-file `<a href="chapter.xhtml#anchor">` links inside a dedicated in-book TOC XHTML page. v1.06 in-book TOC suppression and span/heading scanners left those nav parents with empty children. This release adds `parseTocPageChapterLinks()` in `EpubParser` so the TOC dialog lists chapter titles as indented children under the in-book TOC entry and navigates to the correct chapter targets.
- **Release (GitHub):** https://github.com/ussoewwin/JPN-EPUB-Reader/releases/tag/v1.13

## v1.12

### Manga EPUB Support (Image-native rendering)

- **Feature:** Added native support for Manga-style EPUBs (image-only books).
- **Performance:** Previously, image-heavy EPUBs loaded via text-rendering engines could lead to severe memory bloat, Out-Of-Memory (OOM) crashes, and pagination issues.
- **Implementation:**
  - **Detection:** `EpubParser` now detects Manga EPUBs (fixed-layout, pre-paginated, or purely image-based spine) and extracts image paths directly, skipping heavy text-node conversion.
  - **MangaView:** A new `MangaView` component provides high-performance native rendering for full-page images, featuring a background-decoding pipeline, LRU bitmap caching, and touch-to-turn zones to ensure OOM-free navigation.
  - **Engine Switching:** `ReaderActivity` dynamically switches the rendering engine at runtime. If a Manga EPUB is detected, `MangaView` takes over. Otherwise, it falls back to `VerticalEpubView` or `WebView`.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubBook.kt
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
app/src/main/java/com/jpnepub/reader/manga/MangaView.kt
app/src/main/java/com/jpnepub/reader/ui/ReaderActivity.kt
app/src/main/res/layout/activity_reader.xml
```

## v1.11

### Fragment-range subheading grouping for heavily-fragmented files

- **Symptom:** In certain complex EPUBs (especially those splitting single chapters across multiple files),
  sub-titles such as "一", "二", "三" were either missing from the TOC or, when shown,
  all jumped to the first occurrence instead of the correct chapter section.
  The TOC also displayed titles in a flat, duplicated list.
- **Root cause (1 – Mojibake):** `toc.ncx` declared `encoding="utf-8"` but was actually
  Shift_JIS, garbling TOC titles before they even reached the UI.
- **Root cause (2 – Global synthetic IDs):** Synthetic anchor IDs (`__h0`, `__ps0`)
  were unique only within a single file. `VerticalLayoutEngine` maps all identical
  IDs to the first page encountered, so every "一" jumped to the first file’s first "一".
- **Root cause (3 – Ordinal mismatch):** `EpubParser` incremented `hOrdinal` for every
  `<h*>`, but `ContentExtractor` only incremented `headingOrdinal` when a tag lacked
  an explicit `id`, so synthetic heading IDs drifted between TOC and body.
- **Root cause (4 – Deduplication collision):** `EpubParser.tryAdd` used only the
  plain title text as a deduplication key (`seen.add(plainTitle)`). When "一" appeared
  multiple times in one file, later entries were discarded, collapsing distinct
  subheadings into a single TOC entry.
- **Root cause (5 – Page/Anchor ordering):** `ContentExtractor` emitted `Anchor`
  before `PageBreak`. Because `VerticalLayoutEngine` maps anchors at the current
  page index, the anchor was bound to the page *before* the new page, so taps
  always opened the preceding section.
- **Root cause (6 – No parent-range scoping):** For files split across many spine
  entries (`spineUsage >= 2`), all remaining subheadings were attached to the first
  parent TOC entry pointing at that file, causing every small title to appear under
  the wrong parent or be omitted entirely.
- **Fix:**
  - `EpubParser.kt`: Added `level: Int` to `RawSubheading`; updated
    `findSubheadingsInXhtml` to record each heading’s level. Switched dedup key to
    `"$plain|$id"` so same-title / different-fragId entries survive.
    Added file-scoped prefix to synthetic IDs (`__${hrefPrefix}_h$N` / `__ps$N`)
    so IDs are globally unique across the whole book.
    Replaced the flat "skip all children for heavily-fragmented files" logic with
    fragment-range filtering: for a parent entry, only subheadings whose document
    order falls *after* the parent’s own fragment and *before* the next parent’s
    fragment in the same file are attached as children.
  - `ContentExtractor.kt`: Synchronized `headingOrdinal` increment so it advances
    for **every** `<h*>` tag, matching `EpubParser`. Added file-scoped prefix to
    synthetic IDs (`__${hrefPrefix}_h$N` / `__ps$N`). Added `PageBreak` before
    every synthetic `Anchor` so anchors map to the new page. Added `hasAnchor`
    flag to `PFrame`; `<p>` / `<span>` subheading anchors are skipped when the
    paragraph already contains an `<a>` tag, matching `EpubParser` skip logic.
  - `ReaderActivity.kt`: Updated `ContentExtractor.extractFromBytes` call site to
    pass `spineItem.href` for ID-prefix generation.
  - `VerticalLayoutEngine.kt`: Ensured `PageBreak` creates an empty page when
    pending anchors exist, guaranteeing `anchorPages` maps to the correct page.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
app/src/main/java/com/jpnepub/reader/ui/ReaderActivity.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalLayoutEngine.kt
```

## v1.10

### TOC subheadings — support `<p class="font-1emNN">` pattern and force page breaks

- **Symptom:** In some EPUBs, chapter-level sub-titles formatted as
  `<p class="font-1emNN">` (e.g. `font-1em30`) were missing from the table of
  contents. When they did appear, they were not preceded by a page break, so
  the sub-title flowed into the preceding paragraph instead of starting a new
  page.
- **Root cause:** The subheading scanner (`findSubheadingsInXhtml`) only
  detected the `<p>…<span class="font-1emNN">…</span>…</p>` pattern, ignoring
  cases where the `<p>` element itself carries the `font-1emNN` class. The
  content extractor likewise did not emit a `PageBreak` before the synthetic
  `__ps<N>` anchor, so layout treated the sub-title as inline body text.
- **Fix:**
  - `EpubParser.kt`: Added detection for `<p class="font-1emNN">` (emNum 15‑49)
    as a valid subheading pattern, generating synthetic `__ps<N>` fragment IDs
    with the same ordinal rules used for span-based subheadings.
  - `ContentExtractor.kt`: Extended the `<p>` start-tag handler to emit a
    `ContentNode.PageBreak` followed by `ContentNode.Anchor("__ps$ord")` when
    the paragraph itself has a qualifying `font-1emNN` class. Applied the same
    `PageBreak` addition to the existing `<span class="font-1emNN">` path so
    both patterns consistently start on a new page.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
```

## v1.09

### EPUB loading — fix false `missing OPF` failures on valid files

- **Symptom:** Some valid EPUBs failed to open with
  `Invalid EPUB: missing OPF at OPS/package.opf`, even though they opened
  correctly in other readers.
- **Root cause:** OPF detection relied on a brittle stream-first ZIP path and
  a strict single-key lookup. In some Android `content://` provider flows,
  this made entry discovery/lookup less robust than needed for real-world EPUB
  packaging variations.
- **Fix:** Switched URI parsing to a deterministic `ZipFile` pipeline by first
  copying the content stream to a cache temp file, then enumerating ZIP central
  directory entries. Added canonical resource-path resolution for OPF lookup
  (`\\`/`/`, `./`/`/`, case-insensitive fallback, filename-tail fallback), and
  normalized `container.xml` rootfile paths before lookup.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
```

## v1.08

### TOC extraction — ignore page-list and landmarks navs

- **Symptom:** Some EPUBs showed a mix of real chapter titles
  and bare numeric entries (`2`, `3`, `6`, `7`, …, 50-range, etc.) in
  the table-of-contents dialog, and tapping those numeric rows either
  navigated to wrong pages or appeared as spurious rows in the parent
  hierarchy.
- **Root cause:** The EPUB3 `nav.xhtml` in these books contains three
  separate `<nav>` elements: `epub:type="toc"` (real TOC),
  `epub:type="landmarks"` (Cover / Beginning), and
  `epub:type="page-list"` (print-page numeric anchors). The nav TOC
  parser scanned the whole document with a global `<a>` regex, pulling
  every page-list link (`<a href="chap.xhtml#page_N">N</a>`) into the
  TOC.
- **Fix:** Restricted `parseNavToc` to the body of the first
  `<nav epub:type="toc">` element only, using a small helper
  (`extractTocNavBlock`) that explicitly rejects `landmarks` and
  `page-list` navs via word-boundary checks. The inner-link regex was
  also relaxed to tolerate nested `<span>`/inline markup in `<a>`
  labels before normalization.

### TOC subheading jumps — support span-based subheadings without `id`

- **Symptom:** In some EPUBs, sub-chapter titles rendered as
  `<p>…<span class="font-1emNN">…</span>…</p>` appeared correctly under
  their parent entries, but tapping them always opened the parent
  position instead of the selected subheading.
- **Root cause:** These subheadings are not `<h*>` tags, so the
  previously introduced `__h<N>` synthetic-anchor path (v1.07) didn't
  cover them. When neither the `<p>` nor the `<span>` had an explicit
  `id`, generated child TOC links had no fragment target within the
  chapter file.
- **Fix:** Added a parallel synthetic-anchor scheme `__ps<N>` for
  `<p><span class="font-1emNN">` subheading candidates. An ordinal is
  assigned at parse time in `EpubParser.findSubheadingsInXhtml`, and
  the same ordinal is emitted as `ContentNode.Anchor("__ps<N>")` during
  extraction when the owning `<p>` has no explicit id. Qualifying
  em-range (1.15em – 1.49em) and the counter position (including
  skipped link-bearing `<p>`s) are kept identical on both sides so the
  TOC child rows land exactly on the matching in-page anchor.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
```

## v1.07

### TOC subheading jumps — support headings without explicit `id`

- **Symptom:** In some EPUBs, sub-numbered TOC entries (e.g. `一`, `二`, `三`…)
  appeared under the correct parent title, but tapping them always opened the
  parent heading position instead of the selected subheading.
- **Root cause:** Those subheadings were represented by `<h*>` tags without
  `id` attributes, so generated child TOC links had no fragment target to jump
  within the chapter file.
- **Fix:** Added deterministic synthetic heading anchors (`__h<N>`) for `h1`–`h6`
  without explicit ids, generated consistently in both TOC subheading parsing
  and content extraction so each child TOC row resolves to a real in-page
  anchor.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
```

## v1.06

### TOC navigation — fragment jumps and false child-title expansion

- **Symptom:** In some bundled-volume EPUBs, tapping a TOC entry opened the
  wrong page (often the beginning of the XHTML file), and some parent entries
  showed unrelated repeated child titles in the TOC dialog.
- **Root cause:** Fragment anchors (`#...`) were not consistently preserved
  from parse -> extract -> layout -> view jump, and subheading expansion
  sometimes scanned too far when consecutive TOC entries pointed to the same
  spine file, pulling headings from later unrelated files.
- **Fix:** Added end-to-end anchor mapping (`id`/`xml:id`) to page indices,
  robust fragment decoding/lookup and deferred jump resolution in the view,
  and tightened subheading scan bounds so same-file consecutive entries only
  inspect their own file window.

### TOC extraction stability — skip in-book TOC pages

- **Symptom:** Auto-generated child TOC rows could be polluted by in-book TOC
  pages, producing entries that looked valid but navigated to TOC-like pages
  instead of the actual chapter content.
- **Root cause:** Heuristics for `<p><span class="font-1emNN">...</span></p>`
  extraction treated linked TOC-style rows as chapter subheadings.
- **Fix:** Added suppression heuristics for TOC-like XHTML (`body` class and
  link-shape checks) and ignored span candidates inside `<a>` wrappers during
  subheading extraction.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
app/src/main/java/com/jpnepub/reader/ui/ReaderActivity.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentNode.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalEpubView.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalLayoutEngine.kt
```

## v1.05

### EpubParser — table of contents wrong when one XHTML has many `#fragment` entries

- **Symptom:** Settings → Table of contents showed the **same title many
  times** (or the wrong chapter name) when the navigation document listed
  many entries that all pointed into **one** XHTML spine item with different
  `#fragment` anchors (typical of older bundled-volume EPUBs).
- **Root cause:** `enrichTocEntryWithBodyHeading` ignored the fragment and
  always took the **first** `<h1>`–`<h6>` in that file, so every entry sharing
  the file inherited that one heading.
- **Fix:** If `href` contains `#` and the NCX/nav **title is already
  non-blank**, skip body-based enrichment and keep the navigation title.

### ContentExtractor — parenthesized footnote numbers in body text

- **Symptom:** Inline markers like full-width `(10)`, `(11)` appeared in the
  middle of paragraphs when the publisher wrapped footnote backlinks in
  `<a href="...#chushaku_N">…</a>` (or similar).
- **Root cause:** Anchor inner text was treated as normal prose; this reader
  does not resolve those jumps, so the markers read as noise.
- **Fix:** Treat EPUB3 `noteref` anchors (`epub:type`, `role`) and common
  footnote fragment prefixes (`chushaku`, `chu_`, `fn`, `note_`, …) as
  **footnote references** and omit text and images inside those `<a>`
  elements. In-book TOC links (`#link_NNN`, etc.) are **not** matched and stay
  visible.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
```

## v1.04

### ContentExtractor — do not strip intentional U+3000 between CJK

- **Regression (from v1.03):** `INTRA_CJK_SPACE_RE` originally included
  **U+3000** in the character class to remove. That also removed
  publisher-intended ideographic space between a chapter label and title
  (e.g. `第五章　見出し…` on an in-book TOC page built from
  `<span>第五章</span><span>　見出し…</span>`), so the line looked
  **cramped** with no gap after `章`.
- **Fix:** The pattern now removes only **ASCII space, NBSP, and
  U+2000–U+200A / U+202F / U+205F** between CJK characters — **not U+3000**.
  Split-ruby orphan `TextRun` removal, ASCII edge trimming, and other
  v1.03 behaviour are unchanged.

### Vertical typesetter — upright Latin (A–Z / a–z) in tategaki

- Half-width Latin letters were classified by `needsRotation` and drawn
  rotated 90°, which looked wrong next to vertical Japanese.
- **Fix:** `normalizeForVertical` now maps **A–Z** and **a–z** to
  full-width Latin (U+FF21–FF3A / U+FF41–FF5A), same idea as half-width
  digits → full-width digits. Ruby **base** text now runs through
  `normalizeForVertical` as well so Latin in `<ruby>` bases matches body
  text.

### Files touched

```
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalLayoutEngine.kt
```

## v1.03

### Vertical typesetter — remove spurious one-character gaps (split ruby & CJK spacing)

- **Problem:** In some EPUBs, compound words are split across **multiple
  adjacent `<ruby>` blocks** (one kanji per block with its reading). The
  XHTML pretty-printing between `</ruby>` and `<ruby>` leaves a newline
  and/or spaces that become their own `TextRun`. In vertical layout that
  looks like an extra **blank column** between characters when a compound
  is split across multiple `<ruby>` blocks with junk whitespace between
  closing and opening tags. Separately, **full-width spaces (U+3000)** or narrow
  Unicode spaces inserted between CJK characters for horizontal tracking
  also appeared as one-character gaps when read vertically.
- **Fix:** `ContentExtractor.sanitizeExtractedText()` now (1) strips spaces
  that sit **only between** hiragana/katakana/CJK ideographs, (2) trims
  leading/trailing **ASCII** spaces from each flushed segment (paragraph
  indent `U+3000` is preserved), and (3) **does not emit** `TextRun`s that
  are blank after normalization — so orphan runs that were only
  formatting glue between split-ruby tags are dropped.

### Files touched

```
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
```

## v1.02

### Vertical typesetter — illustration scale (gaiji vs cover vs body art)

- **Problem:** All small bitmaps were treated as inline gaiji whenever
  both sides were ≤ 256 px. Illustrations marked `class="inline_01"`
  (e.g. tall narrow plates around 76 × 128 px in some EPUBs)
  were shrunk to a single em-box and looked like a tiny stamp next to the
  text.
- **Fix:** `ContentNode.Image` now carries the `<img>` / SVG `<image>`
  `class` attribute (`cssClass`). `VerticalLayoutEngine` classifies each
  image into **GAIJI** (character-sized inline), **FULLPAGE** (cover /
  full-bleed plate), or **HALFPAGE** (centered illustration, at most half
  the text area in width and height), using publisher classes first:
  - **GAIJI:** `gaiji`, `gaiji-line`, `gaiji-wide`, or no class with both
    dimensions ≤ 64 px (legacy EPUB fallback).
  - **FULLPAGE:** `fit`, `cover`, `full`, `pagefit*`, `page80*`, or no
    class with short side ≥ 600 px (typical cover bitmaps with no class).
  - **HALFPAGE:** `inline`, `inline_01`, `inline_001`, etc., or remaining
    cases — drawn centred with aspect ratio preserved.
- **Regression addressed:** After an interim change that scaled every
  non-gaiji image to “half page”, bare cover images (e.g. `style="width:100%;
  height:100%"` with no class) were also halved. They are **FULLPAGE**
  again via the short-side ≥ 600 px rule; `class="fit"` plates stay
  full-area as well.

### Files touched

```
app/src/main/java/com/jpnepub/reader/vrender/ContentNode.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalLayoutEngine.kt
```

## v1.01

### Bookshelf — fix metadata that was always "Untitled / Unknown"

- `EpubParser` now strips Dublin Core namespace prefixes before
  comparing OPF metadata tag names. The OPF parser was running with
  `isNamespaceAware = false`, so `<dc:title>`, `<dc:creator>` and
  `<dc:language>` came through verbatim as `dc:title`, `dc:creator`,
  `dc:language` and never matched the `title` / `creator` / `language`
  literals. Almost every real-world EPUB 3 ships these tags namespaced,
  so the bookshelf was permanently showing "Untitled / Unknown".
- When the same metadata tag appears multiple times (series titles,
  alternate spellings) the first non-empty value now wins instead of
  being overwritten by a later empty payload.

### Vertical typesetter — real chapter headings

- New `ContentNode.PageBreak` and `ContentNode.Heading(parts, level)`
  nodes. `ContentExtractor` now recognises `<h1>`–`<h6>` as proper
  heading units instead of folding them into the regular paragraph
  stream.
- A `PageBreak` is inserted in front of every heading (suppressed at
  the very start of a chapter to avoid blank pages), so chapter and
  section titles always begin on the first column of a fresh page and
  never get glued onto the previous body paragraph.
- Headings are typeset bold and at a level-dependent enlargement:
  `h1 = 1.6×`, `h2 = 1.4×`, `h3 = 1.25×`, `h4`–`h6 = 1.15×`.
  After the heading the engine forces a column break so the body text
  starts in its own column.
- `PositionedGlyph` gained `sizeScale` and `bold`. `VerticalEpubView`
  saves `paint.textSize` / `isFakeBoldText`, applies the heading
  values, and restores them inside a `try`/`finally` so the rest of
  the page is never affected.

### Gaiji (外字) inside chapter headings

- `Heading` no longer carries a flat string — it now carries a list
  of `HeadingPart.Text` / `HeadingPart.Image` segments, so an inline
  legacy-form character delivered as `<img class="gaiji">` inside an
  `<h*>` survives extraction.
- `VerticalLayoutEngine` lays out heading characters and heading
  images alternately. Heading-mode gaiji are sized to fit a single
  scaled em-box, advance by the same amount as a heading character,
  and stay column-aligned with the surrounding text.

### Table of contents — fix garbled chapter titles

- Many publishers leave a `〓` (U+3013, GETA MARK) in the NCX text
  where the body has a gaiji `<img>`, since plain text inside NCX
  cannot host an image. On Android these placeholder marks render as
  thick black bars and look like mojibake. The TOC parser now strips
  `〓` and `■` runs and collapses the resulting whitespace.
- `EpubParser` additionally re-reads the body XHTML each TOC entry
  points to, picks up the first `<h*>` element, and stores its
  ordered `TextPart` / `ImagePart` segments on the `TocEntry` as
  `titleParts`. The TOC display can therefore reconstruct the real
  chapter title — including the gaiji image — instead of relying on
  whatever the NCX placeholder happened to be.
- The TOC `AlertDialog` now uses a custom `ArrayAdapter` whose
  entries are `SpannableStringBuilder`s with a custom
  `CenteredImageSpan`. The span sizes the gaiji bitmap to the actual
  list-item text size and centres the image vertically against the
  text, so a gaiji character looks like a real character of the same
  size sitting on the same baseline rather than floating above the
  line or collapsing into a tiny square.
- `<rt>` / `<rp>` content is filtered out while extracting the body
  heading, so phonetic text from ruby markup never leaks into the TOC
  entry.

### Files touched

```
app/src/main/java/com/jpnepub/reader/epub/EpubParser.kt
app/src/main/java/com/jpnepub/reader/ui/ReaderActivity.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentExtractor.kt
app/src/main/java/com/jpnepub/reader/vrender/ContentNode.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalEpubView.kt
app/src/main/java/com/jpnepub/reader/vrender/VerticalLayoutEngine.kt
```

## v1.0

Initial public release of the rewritten native Canvas-based vertical
typesetting engine.

- Complete `ContentNode` / `ContentExtractor` /
  `VerticalLayoutEngine` / `VerticalEpubView` pipeline replacing the
  previous WebView-only renderer.
- Right-to-left columns, top-to-bottom characters, OpenType `vert` /
  `vkrn` / `vpal` / `vhal` features pinned to Japanese locale.
- Latin / dash / ellipsis rotation around the ink bounding box, with
  re-centering to the column axis.
- JLReq / JIS X 4051 bracket positioning (`「『（` shifted into the
  bottom half of the em-box, `」』）` into the top half).
- Half-width digit / punctuation normalisation to full-width for
  vertical reading.
- Inline gaiji rendering for body text (early heuristic: small `<img>`
  bitmaps sized to the em-box; **v1.02** replaced this with class- and
  dimension-based rules — see **v1.02**).
- Tap-zone page turning, dark mode, configurable font size, bold
  toggle, table-of-contents jump, RTL page direction toggle.
- App icon set (mdpi → xxxhdpi mipmaps and a 512 × 512 Play Store
  icon under `assets/`).
