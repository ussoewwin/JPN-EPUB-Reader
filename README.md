# JPN-EPUB-Reader

A **vertical-writing EPUB reader for Android**, purpose-built for
Japanese text and obsessive about not producing garbled characters
(*mojibake*).

The app ships with a custom native Canvas-based typesetting engine
that replaces the usual WebView approach, so Japanese books render
the way they should: right-to-left columns, proper em-box positioning
of brackets and punctuation, correct rotation of Latin / dashes /
ellipses, and pixel-perfect page boundaries that never skip.

## Features

### No more mojibake

- **ICU4J charset auto-detection.** Byte stream is classified by
  (1) BOM, (2) the `encoding` declared in the XML/HTML prolog, and
  (3) ICU4J statistical detection.  Shift_JIS and EUC-JP inputs
  decode as reliably as UTF-8.
- **CJK font fallback.** `Noto Sans/Serif CJK JP`, `Source Han
  Sans/Serif`, `Hiragino`, `Yu Gothic/Mincho`, `Meiryo` — tried in
  that order before ever touching a Latin-only fallback.
- **Explicit Unicode ranges.** CJK unified ideographs and their
  extensions (U+2E80-9FFF, U+F900-FAFF, U+FE30-FE4F, U+20000-2FA1F)
  are wired to the CJK fallback via `@font-face unicode-range`.
- **WebView `defaultTextEncodingName` forced to UTF-8** as a safety
  net for books that ship without a charset declaration.

### Real Japanese vertical writing

The vertical renderer is NOT a WebView with `writing-mode: vertical-rl`
slapped on. It is a custom `View` that:

- Pre-computes the exact pixel position of every glyph before drawing,
  so pagination is deterministic and never skips a page.
- Lays out right-to-left columns, top-to-bottom characters.
- Enables the OpenType features required for tategaki (`vert`, `vkrn`,
  `vpal`, `vhal`) and pins the text locale to Japan so the shaper
  cannot fall back to Chinese glyph variants.
- Rotates Latin letters, half-width kana, dashes, and horizontal
  ellipses 90 degrees clockwise **around the actual ink bounding box**,
  then re-centers them to the column axis — so `A`, `...`, `--`, and
  `─` all sit cleanly on the vertical line. When applying Canvas
  rotation, OpenType `'vert'` is temporarily cleared so wavy dashes
  and tildes are not double-rotated; runs carrying CSS
  `text-orientation: sideways` / `upright` classes (collected into
  `EpubBook.textOrientationClasses`) skip extra Canvas rotation.
- Shifts Japanese opening / closing brackets (`「『（`, `」』）`) into
  their proper half of the em-box per JLReq / JIS X 4051, eliminating
  the usual "brackets collide with the preceding character" bug.
- Normalizes half-width ASCII digits (0-9) and common punctuation
  (!, ?, %) to their full-width counterparts so numerals read
  naturally upright in a vertical column.
- Supports inline gaiji (external / legacy-form kanji) images that
  most Japanese e-books use. `ImageRoleClassifier` and
  `VerticalLayoutEngine` read each `<img>` / SVG `<image>` `class` and
  classify the bitmap as **GAIJI** (character-sized inline in the
  em-box), **FULLPAGE** (cover / full-bleed plate), or **HALFPAGE**
  (centered body illustration). Publisher classes such as `gaiji`,
  `gaiji-line`, suffix-less `class_s*` digit stems (e.g. `class_s3*`,
  `class_s2K*`, `class_s9GY`), `fit`, `cover`, and `inline_01` are
  honoured first; small unclassified bitmaps fall back to dimension
  heuristics so tall plates are not shrunk to a single character slot.

### Reader features

- EPUB 2 and EPUB 3, including books opened via `content://` URIs
  (OPF discovery uses a cache-temp `ZipFile` pipeline with tolerant
  path resolution).
- **Table of contents:** Resolves TOC sources in spec order:
  (1) OPF manifest `properties="nav"`, (2) EPUB 2 NCX
  (`application/x-dtbncx+xml`), and (3) fallback scan of
  `<nav epub:type="toc">` only when neither is declared (preventing
  broken in-book `<nav>` pages in EPUB 2.0 files from overriding a
  valid `toc.ncx`). Preserves nested NCX `<navPoint>` parent/child
  hierarchies via a stack-based parser. Page-list and landmark navs
  are ignored. Synthetic subheadings for `<h*>` and `font-1emNN`
  patterns without `id`; fragment-range grouping for heavily
  fragmented spines; chapter lists parsed from in-book TOC pages
  (sparse-nav reprints with cross-file links only in the body TOC).
- Chapter navigation: previous / next chapter, table-of-contents jump,
  and a **whole-book page slider** overlay (tapping the bottom 15% of
  the screen) with cross-chapter seeking:
  - For text EPUBs, estimates per-spine content weights asynchronously
    on `Dispatchers.Default` (visible characters minus `<rt>`/`<rp>`/
    `<script>`/`<style>`/tags/whitespace, `400` for image-only pages,
    `1` for empty spacers) to map a 0–1000 range across all chapters.
    Dragging within the current chapter updates `VerticalEpubView`
    live; dragging across chapters previews the target chapter title,
    chapter number, and whole-book percentage and loads that chapter at
    the fractional page position on release (`VerticalEpubView` and
    `WebView`).
  - For manga EPUBs, seeks across the flat full-book page list on
    release.
  - Mirrors `SeekBar` direction automatically when `rtlPageTurn` is
    enabled so page 1 starts on the right edge.
- **Rendering routes** (chosen when the book opens):
  - **VerticalEpubView** — native Canvas vertical typesetter (default
    for Japanese vertical fiction).
  - **MangaView** — image-only manga EPUBs (fixed-layout,
    pre-paginated, or image-only spine) with background decode and
    LRU bitmap cache.
  - **WebView** — horizontal writing mode.
  Manga detection counts only image-only spine pages, so vertical
  fiction with body text plus inline illustrations stays on the text
  engine instead of opening in `MangaView`.
- Font size: 12-32 sp, persisted across sessions.
- Dark mode.
- Bold text toggle (uses real bold glyphs from Noto Serif CJK JP when
  available, with a synthesized fake-bold fallback).
- Tap-zone page turning: left third = previous page, right third =
  next page, center = toggle menu bars, bottom 15% = toggle whole-book
  page slider. Direction is swappable to match right-to-left reading
  of Japanese books.

## Build

### Requirements

- Android Studio Hedgehog (2023.1.1) or newer
- JDK 17
- Android SDK 34+ (`minSdk 26`, `targetSdk 35`, `compileSdk 36`)

### Steps

1. Open the project in Android Studio.
2. Let Gradle sync.
3. Run on a device or emulator.

```bash
# Command line:
./gradlew assembleDebug
```

The resulting APK is named `JPN-EPUB-Reader-1.0.0-debug.apk` under
`app/build/outputs/apk/debug/`.

## Project layout

```
app/src/main/java/com/jpnepub/reader/
+-- epub/
|   +-- EpubParser.kt            EPUB parse, TOC, encoding, manga & orientation scan
+-- renderer/
|   +-- EpubRenderer.kt          HTML preparation for the WebView
|   +-- ReaderConfig.kt          Reader settings (persisted)
+-- manga/
|   +-- MangaView.kt             High-performance native Manga viewer
+-- vrender/
|   +-- ContentNode.kt           Semantic content unit (TextRun / Ruby / Image / breaks)
|   +-- ContentExtractor.kt      XHTML -> ContentNode conversion
|   +-- ImageRoleClassifier.kt   Gaiji / half-page / full-page image role scoring
|   +-- VerticalLayoutEngine.kt  Pure typesetter (ContentNode -> positioned glyphs)
|   +-- VerticalEpubView.kt      Custom View that draws positioned glyphs on a Canvas
+-- ui/
    +-- MainActivity.kt          Bookshelf screen
    +-- BookshelfAdapter.kt      Bookshelf list
    +-- ReaderActivity.kt        Reader screen (engine routing, TOC, whole-book slider)
```

## Root causes of mojibake and how this project fixes each one

| Cause | Fix |
|---|---|
| EPUB file is encoded as Shift_JIS / EUC-JP | ICU4J statistical detection after BOM and declared-charset checks |
| Device has no glyph for the requested character | `@font-face` with explicit CJK Unicode ranges that fan out to Noto CJK, Source Han, Hiragino, Yu Gothic, Meiryo |
| XML prolog declares a wrong or missing encoding | BOM -> prolog -> ICU4J chain, any one of which can recover |
| WebView default encoding fight | `defaultTextEncodingName = "UTF-8"` plus forced `<meta charset="UTF-8">` injection |
| Publisher CSS prefers a Latin-only family | Font fallback stylesheet is injected with `!important` so CJK families win |
| Punctuation / dashes / ellipses rendered horizontally in vertical text | Explicit 90-degree rotation with ink-bbox-centered pivot in the native renderer |
| Brackets collide with the previous character in vertical text | Per-glyph y-shift based on the actual ink bounds, targeting JLReq / JIS X 4051 positions |

## Changelog

The most recent release is **v1.20**.
See [`md/changelog.md`](md/changelog.md) for the full release history.

## License

MIT License.
