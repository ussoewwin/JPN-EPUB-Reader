package com.jpnepub.reader.vrender

import android.graphics.Paint
import android.graphics.RectF
import com.jpnepub.reader.epub.TextOrientation

/**
 * 縦書き組版エンジン。
 *
 * 入力: ContentNode のリスト + ページサイズ + スタイルパラメータ
 * 出力: Page のリスト (各ページに配置済み PositionedGlyph/PositionedImage)
 *
 * 方針:
 *  - 各文字を em-box (fontSize × fontSize) の中央に配置する
 *  - カラム(縦1列) は右端から左へ進める
 *  - 1カラム内では上から下へ1文字ずつ配置
 *  - Latin/ASCII は 90度時計回りに回転 (縦中横は未対応。v1では単純回転)
 *  - ルビは基字の右側に小さく配置
 *  - 画像は現在カラム位置から左に画像幅分を確保してインライン配置
 *  - <p> の冒頭は1字分字下げ
 *
 * これにより物理ピクセル座標が事前に確定するため、ページネーションに揺れが無い。
 */
data class PositionedGlyph(
    val text: String,
    val x: Float,           // 描画原点 X (textAlign=CENTER のCX)
    val y: Float,           // 描画原点 Y (ベースライン)
    val rotated: Boolean,   // 90度時計回り回転が必要か (Latin等)
    val isRuby: Boolean,    // ルビ小文字として描画するか
    val sizeScale: Float = 1.0f, // フォントサイズ倍率 (見出しで 1.0 より大)
    val bold: Boolean = false,   // 明示的に太字で描画するか (見出し)
)

data class PositionedImage(
    val src: String,
    val bounds: RectF,      // 描画先の矩形 (物理座標)
)

data class Page(
    val glyphs: List<PositionedGlyph>,
    val images: List<PositionedImage>,
)

/**
 * 組版結果。ページ列に加えて、アンカー id → そのアンカー以降のコンテンツが
 * 最初に現れるページ index のマップを持つ。`#fragment` ジャンプに使う。
 */
data class LayoutResult(
    val pages: List<Page>,
    val anchors: Map<String, Int>,
)

/**
 * 画像の用途分類。
 *  GAIJI    … 文字相当の外字。本文中に em-box 大でインライン配置。
 *  FULLPAGE … 表紙/扉/全面挿絵。本文領域いっぱいに収まる最大サイズで中央配置。
 *  HALFPAGE … 本文挿絵。本文領域の縦横とも半分以内で中央配置。
 */
private enum class ImageClass { GAIJI, FULLPAGE, HALFPAGE }

class VerticalLayoutEngine(
    private val pageW: Int,
    private val pageH: Int,
    private val paint: Paint,
    private val rubyPaint: Paint,
    private val paddingLeft: Int,
    private val paddingTop: Int,
    private val paddingRight: Int,
    private val paddingBottom: Int,
    private val lineHeightRatio: Float = 1.0f,   // 文字送り量 (em単位, 1.0=詰め)
    private val columnGapRatio: Float = 0.4f,    // カラム間アキ (em単位)
    // 自動段落インデントは 0 にする。多くの日本語 EPUB では
    // 段落冒頭に "　" (U+3000 全角空白) を明示的に置いているため、
    // 自動で追加するとインデントが二重になる。
    private val paraIndentEm: Float = 0.0f,
    /**
     * 画像のピクセル寸法を返す。外字(gaiji)インライン判定に使う。
     * null を返した場合は判定不能として全面ページ扱いとする。
     */
    private val imageSizeResolver: (String) -> Pair<Int, Int>? = { null },
    /**
     * CSS class -> text-orientation policy (EpubBook.textOrientationClasses を渡す)。
     *
     * TextRun.cssClass に含まれる class 名のいずれかが SIDEWAYS/UPRIGHT を
     * 持っていれば、該当文字は回転しない（フォントが既に横向き/正立グリフを
     * 返すため、これ以上回すと二重回転になる）。
     */
    private val textOrientationClasses: Map<String, TextOrientation> = emptyMap(),
) {

    fun layout(content: List<ContentNode>): LayoutResult {
        val pages = mutableListOf<Page>()
        val anchors = HashMap<String, Int>()
        val fontSize = paint.textSize
        if (fontSize <= 0f || pageW <= 0 || pageH <= 0) {
            return LayoutResult(emptyList(), emptyMap())
        }

        val rubySize = rubyPaint.textSize
        val advance = fontSize * lineHeightRatio                // 1文字進む量
        val rubyGap = rubySize * 0.1f                           // 基字とルビの隙間
        val columnWidth = fontSize + rubySize + rubyGap + fontSize * columnGapRatio

        val topEdge = paddingTop.toFloat()
        val bottomEdge = (pageH - paddingBottom).toFloat()
        val rightEdge = (pageW - paddingRight).toFloat()
        val leftEdge = paddingLeft.toFloat()

        // 各カラムの中心Xは rightEdge - fontSize/2 から始め、columnWidth ずつ左へ
        val firstColCenterX = rightEdge - fontSize / 2f

        // 基字ベースライン補正: CENTER揃え + 上端を topEdge に合わせたいので
        // fontMetrics を見てアセント分下げる
        val fm = paint.fontMetrics
        val ascent = -fm.ascent
        val firstRowBaseline = topEdge + ascent

        var currentGlyphs = mutableListOf<PositionedGlyph>()
        var currentImages = mutableListOf<PositionedImage>()
        var colIndex = 0              // 現ページ内の何本目のカラムか (0 = 右端)
        var rowY = firstRowBaseline   // 次に置くベースラインY
        var isFirstGlyphOfColumn = true

        fun currentColumnCenterX(): Float = firstColCenterX - columnWidth * colIndex

        fun startNewColumn() {
            colIndex++
            rowY = firstRowBaseline
            isFirstGlyphOfColumn = true
            // カラムがページ左端を超えたらページ確定して次ページへ
            val nextCenter = firstColCenterX - columnWidth * colIndex
            if (nextCenter - fontSize / 2f < leftEdge) {
                pages.add(Page(currentGlyphs, currentImages))
                currentGlyphs = mutableListOf()
                currentImages = mutableListOf()
                colIndex = 0
                rowY = firstRowBaseline
            }
        }

        fun advanceOneChar() {
            rowY += advance
            isFirstGlyphOfColumn = false
            if (rowY + fm.descent > bottomEdge) {
                startNewColumn()
            }
        }

        fun indentIfParagraphStart(firstCharInPara: Boolean) {
            if (firstCharInPara && isFirstGlyphOfColumn) {
                rowY += advance * paraIndentEm
            }
        }

        var pendingParaIndent = false

        // アンカーは 0 幅のため、直後に現れる最初のコンテンツが載るページを
        // 記録したい。`pending` に積んで、次の glyph/image 投入時に解決する。
        val pendingAnchorIds = mutableListOf<String>()
        fun resolvePendingAnchors() {
            if (pendingAnchorIds.isEmpty()) return
            val idx = pages.size
            for (id in pendingAnchorIds) {
                if (id !in anchors) anchors[id] = idx
            }
            pendingAnchorIds.clear()
        }

        for ((nodeIndex, node) in content.withIndex()) {
            when (node) {
                is ContentNode.TextRun -> {
                    val chars = node.text
                    val textCssClass = node.cssClass
                    var firstChar = pendingParaIndent
                    pendingParaIndent = false
                    for (chIdx in chars.indices) {
                        val rawCh = chars[chIdx]
                        // 改行・タブは可視文字ではない。意図的な改行は <br> → LineBreak で
                        // 別経路に入るので、TextRun 内に紛れこんだ \n は無視する方が安全。
                        // (EPUB の XHTML 整形由来の改行が TextRun に残ってカラムが折れる
                        //  事故を防ぐ)
                        if (rawCh == '\n' || rawCh == '\r' || rawCh == '\t') {
                            continue
                        }
                        // 縦書きでは半角 ASCII 数字を全角数字に正規化する。
                        // 半角のままだと em-box 内でグリフが細く浮いて見え、さらに
                        // needsRotation で横倒しになってしまうため、全角へ寄せて縦に
                        // 素直に並べる方が読みやすい。
                        val ch = normalizeForVertical(rawCh)
                        if (firstChar) {
                            indentIfParagraphStart(true)
                            firstChar = false
                        }
                        if (rowY + fm.descent > bottomEdge) {
                            startNewColumn()
                        }
                        val rotated = needsRotation(ch, textCssClass)
                        val cx = currentColumnCenterX()
                        resolvePendingAnchors()
                        currentGlyphs.add(
                            PositionedGlyph(
                                text = ch.toString(),
                                x = cx,
                                y = rowY,
                                rotated = rotated,
                                isRuby = false,
                            )
                        )
                        advanceOneChar()
                    }
                }
                is ContentNode.Ruby -> {
                    // 基字を1文字ずつ配置しつつ、ルビ文字は基字の右側に小さく
                    val base = node.base
                    val ruby = node.ruby
                    if (base.isEmpty()) continue
                    if (pendingParaIndent) {
                        indentIfParagraphStart(true)
                        pendingParaIndent = false
                    }
                    val baseStartY = rowY
                    // ルビノードには現在 cssClass を伝播していない（Ruby には
                    // cssClass フィールドが無い）。本リーダーでは rt/rp を捨てて
                    // base のみを表示する方針のため、base 側の回転判定は TextRun
                    // と同等に扱う。base 文字は親 class を継承していることが多い
                    // ため、直前の TextRun と同様に DEFAULT 扱いでフォールバック
                    // する（side: sideways class 内のルビは稀）。
                    val baseCssClass = ""
                    // 基字を置く (必要なら途中でカラム折返し)
                    for (raw in base) {
                        val ch = normalizeForVertical(raw)
                        if (rowY + fm.descent > bottomEdge) {
                            startNewColumn()
                        }
                        val cx = currentColumnCenterX()
                        resolvePendingAnchors()
                        currentGlyphs.add(
                            PositionedGlyph(
                                text = ch.toString(),
                                x = cx,
                                y = rowY,
                                rotated = needsRotation(ch, baseCssClass),
                                isRuby = false,
                            )
                        )
                        advanceOneChar()
                    }
                    // ルビ文字をカラム右側に均等配置
                    if (ruby.isNotEmpty()) {
                        // baseStartY は「基字1文字目のベースライン」。
                        // 基字の縦占有範囲は [baseStartY - ascent, baseStartY - ascent + advance*base.length]
                        // ルビを基字範囲内で均等割付する。
                        val baseSpanTop = baseStartY - ascent
                        val baseSpanBottom = baseSpanTop + advance * base.length
                        val rubyFm = rubyPaint.fontMetrics
                        val rubyAscent = -rubyFm.ascent
                        val rubyStep = (baseSpanBottom - baseSpanTop) / ruby.length
                        // ルビX位置: カラム中央から右に (fontSize/2 + rubyGap + rubySize/2)
                        // ただし配置のカラム中央Xは、基字1文字目があったカラム基準で。
                        // 簡便化: 現在の colIndex を使う (カラム折返しが起きている場合はズレるが許容)
                        val rubyBaseColX = currentColumnCenterX()
                        val rubyX = rubyBaseColX + fontSize / 2f + rubyGap + rubySize / 2f
                        for ((i, rc) in ruby.withIndex()) {
                            val topOfRubyChar = baseSpanTop + rubyStep * i
                            val rubyBaseline = topOfRubyChar + rubyAscent + (rubyStep - (rubyFm.descent + rubyAscent)) / 2f
                            currentGlyphs.add(
                                PositionedGlyph(
                                    text = rc.toString(),
                                    x = rubyX,
                                    y = rubyBaseline,
                                    rotated = false,
                                    isRuby = true,
                                )
                            )
                        }
                    }
                }
                is ContentNode.Image -> {
                    // ImageRoleClassifier が class / ラッパー / 行内文脈 / 寸法 / 前後ノードを
                    // 総合して GAIJI / FULLPAGE / HALFPAGE / SKIP を決める。
                    val dims = imageSizeResolver(node.src)
                    val role = ImageRoleClassifier.classify(
                        ImageRoleClassifier.Input(
                            cssClass = node.cssClass,
                            wrapperClass = node.wrapperClass,
                            inlineInText = node.inlineInText,
                            dims = dims,
                            prevNode = content.getOrNull(nodeIndex - 1),
                            nextNode = content.getOrNull(nodeIndex + 1),
                        )
                    )
                    if (role == ImageRoleClassifier.Role.SKIP) {
                        // トラッキング用 1×1 ピクセル等は描画しない。
                    } else {
                    val classification = when (role) {
                        ImageRoleClassifier.Role.GAIJI -> ImageClass.GAIJI
                        ImageRoleClassifier.Role.FULLPAGE -> ImageClass.FULLPAGE
                        ImageRoleClassifier.Role.HALFPAGE -> ImageClass.HALFPAGE
                        ImageRoleClassifier.Role.SKIP -> ImageClass.HALFPAGE
                    }
                    val isInlineGaiji = classification == ImageClass.GAIJI

                    if (isInlineGaiji) {
                        if (pendingParaIndent) {
                            indentIfParagraphStart(true)
                            pendingParaIndent = false
                        }
                        if (rowY + fm.descent > bottomEdge) {
                            startNewColumn()
                        }
                        // class で gaiji 確定だが寸法が取れない場合は正方形扱い。
                        val iw = dims?.first ?: 1
                        val ih = dims?.second ?: 1
                        val cx = currentColumnCenterX()
                        // em-box に内接するサイズでアスペクト比を保つ。
                        // ほとんどの外字は正方形だが念のため。
                        val aspect = iw.toFloat() / ih.toFloat()
                        val targetH: Float
                        val targetW: Float
                        if (aspect >= 1f) {
                            targetW = fontSize
                            targetH = fontSize / aspect
                        } else {
                            targetH = fontSize
                            targetW = fontSize * aspect
                        }
                        // 現在の文字セルの上端 (ベースラインから ascent 分上)
                        val cellTop = rowY - ascent
                        val drawLeft = cx - targetW / 2f
                        val drawTop = cellTop + (fontSize - targetH) / 2f
                        resolvePendingAnchors()
                        currentImages.add(
                            PositionedImage(
                                src = node.src,
                                bounds = RectF(
                                    drawLeft,
                                    drawTop,
                                    drawLeft + targetW,
                                    drawTop + targetH
                                )
                            )
                        )
                        advanceOneChar()
                    } else {
                        // 挿絵 / 表紙: 1 枚で 1 ページを占有する。
                        //   FULLPAGE → 本文領域いっぱいに収まる最大サイズで中央配置
                        //   HALFPAGE → 本文領域の縦横とも半分以内で中央配置
                        // どちらも元のアスペクト比は維持する。寸法不明時は正方形扱い。
                        if (currentGlyphs.isNotEmpty() || currentImages.isNotEmpty()) {
                            pages.add(Page(currentGlyphs, currentImages))
                            currentGlyphs = mutableListOf()
                            currentImages = mutableListOf()
                            colIndex = 0
                            rowY = firstRowBaseline
                        }
                        val areaW = rightEdge - leftEdge
                        val areaH = bottomEdge - topEdge
                        val scale = if (classification == ImageClass.FULLPAGE) 1.0f else 0.5f
                        val maxW = areaW * scale
                        val maxH = areaH * scale
                        val (iw, ih) = dims ?: Pair(1, 1)
                        val aspect = iw.toFloat() / ih.toFloat()
                        var targetW = maxW
                        var targetH = targetW / aspect
                        if (targetH > maxH) {
                            targetH = maxH
                            targetW = targetH * aspect
                        }
                        val centerX = (leftEdge + rightEdge) / 2f
                        val centerY = (topEdge + bottomEdge) / 2f
                        val drawLeft = centerX - targetW / 2f
                        val drawTop = centerY - targetH / 2f
                        resolvePendingAnchors()
                        currentImages.add(
                            PositionedImage(
                                src = node.src,
                                bounds = RectF(
                                    drawLeft,
                                    drawTop,
                                    drawLeft + targetW,
                                    drawTop + targetH
                                )
                            )
                        )
                        pages.add(Page(currentGlyphs, currentImages))
                        currentGlyphs = mutableListOf()
                        currentImages = mutableListOf()
                        colIndex = 0
                        rowY = firstRowBaseline
                        isFirstGlyphOfColumn = true
                        pendingParaIndent = false
                    }
                    }
                }
                is ContentNode.ParaBreak -> {
                    // 段落区切り: 現在カラムを閉じて次カラムへ、次文字で字下げ
                    if (!isFirstGlyphOfColumn) {
                        startNewColumn()
                    }
                    pendingParaIndent = true
                }
                is ContentNode.LineBreak -> {
                    if (!isFirstGlyphOfColumn) {
                        startNewColumn()
                    }
                    pendingParaIndent = false
                }
                is ContentNode.Anchor -> {
                    // 0 幅マーカー。実際のページ index は、後続の最初の
                    // glyph/image を配置した時点で確定させる。
                    if (node.id.isNotEmpty()) pendingAnchorIds.add(node.id)
                }
                is ContentNode.PageBreak -> {
                    // 強制改ページ。既に何か出力されているときのみ現ページを確定し、
                    // まだ1文字も出していない状態では無視する (先頭で空ページ防止)。
                    if (currentGlyphs.isNotEmpty() || currentImages.isNotEmpty()) {
                        pages.add(Page(currentGlyphs, currentImages))
                        currentGlyphs = mutableListOf()
                        currentImages = mutableListOf()
                        colIndex = 0
                        rowY = firstRowBaseline
                        isFirstGlyphOfColumn = true
                    }
                    // PageBreak の直後に Anchor がある場合、pendingAnchorIds が解決される
                    // までは pages.size が古いままなので、空でも新しいページを開始して
                    // 次のコンテンツが新しいページに載るようにする。
                    if (pendingAnchorIds.isNotEmpty()) {
                        pages.add(Page(currentGlyphs, currentImages))
                        currentGlyphs = mutableListOf()
                        currentImages = mutableListOf()
                        colIndex = 0
                        rowY = firstRowBaseline
                        isFirstGlyphOfColumn = true
                    }
                    pendingParaIndent = false
                }
                is ContentNode.Heading -> {
                    // 見出し: 本文より大きく・太字で描画する専用行。
                    // 必ずカラム先頭から開始する (途中から見出しが始まるのは避ける)。
                    if (!isFirstGlyphOfColumn) {
                        startNewColumn()
                    }
                    val scale = headingScale(node.level)
                    val headingAdvance = advance * scale
                    // 拡大字のem-box下端でオーバーフロー判定するための係数
                    val scaledDescent = fm.descent * scale
                    val scaledAscent = ascent * scale
                    val scaledFont = fontSize * scale

                    fun placeHeadingChar(ch: Char) {
                        if (rowY + scaledDescent > bottomEdge) {
                            startNewColumn()
                        }
                        // HeadingPart には cssClass を載せていないため、見出し内の
                        // 文字は DEFAULT 扱いでフォールバックする。見出し内で
                        // sideways class が使われることは稀。
                        val rotated = needsRotation(ch, "")
                        val cx = currentColumnCenterX()
                        resolvePendingAnchors()
                        currentGlyphs.add(
                            PositionedGlyph(
                                text = ch.toString(),
                                x = cx,
                                y = rowY,
                                rotated = rotated,
                                isRuby = false,
                                sizeScale = scale,
                                bold = true,
                            )
                        )
                        rowY += headingAdvance
                        isFirstGlyphOfColumn = false
                    }

                    fun placeHeadingImage(src: String) {
                        // 見出し中の外字 (gaiji) を 1 文字分の em-box にインライン配置する。
                        // 寸法不明なら正方形扱いで em-box にフィット。
                        if (rowY + scaledDescent > bottomEdge) {
                            startNewColumn()
                        }
                        val dims = imageSizeResolver(src)
                        val aspect = if (dims != null && dims.first > 0 && dims.second > 0) {
                            dims.first.toFloat() / dims.second.toFloat()
                        } else {
                            1f
                        }
                        val targetH: Float
                        val targetW: Float
                        if (aspect >= 1f) {
                            targetW = scaledFont
                            targetH = scaledFont / aspect
                        } else {
                            targetH = scaledFont
                            targetW = scaledFont * aspect
                        }
                        val cx = currentColumnCenterX()
                        val cellTop = rowY - scaledAscent
                        val drawLeft = cx - targetW / 2f
                        val drawTop = cellTop + (scaledFont - targetH) / 2f
                        resolvePendingAnchors()
                        currentImages.add(
                            PositionedImage(
                                src = src,
                                bounds = RectF(
                                    drawLeft,
                                    drawTop,
                                    drawLeft + targetW,
                                    drawTop + targetH
                                )
                            )
                        )
                        rowY += headingAdvance
                        isFirstGlyphOfColumn = false
                    }

                    for (part in node.parts) {
                        when (part) {
                            is ContentNode.HeadingPart.Text -> {
                                val chars = part.text.filter { it != '\n' && it != '\r' && it != '\t' }
                                for (rawCh in chars) {
                                    placeHeadingChar(normalizeForVertical(rawCh))
                                }
                            }
                            is ContentNode.HeadingPart.Image -> {
                                placeHeadingImage(part.src)
                            }
                        }
                    }
                    // 見出し直後は必ず次カラムへ回し、本文と同じカラムに続かないようにする。
                    if (!isFirstGlyphOfColumn) {
                        startNewColumn()
                    }
                    pendingParaIndent = false
                }
            }
        }

        // 直後に可視グリフが無いアンカー (空見出し等) は、現在組み立て中のページ
        // または最終確定ページに紐づける。
        if (pendingAnchorIds.isNotEmpty()) {
            val targetIdx = when {
                currentGlyphs.isNotEmpty() || currentImages.isNotEmpty() -> pages.size
                pages.isNotEmpty() -> pages.size - 1
                else -> 0
            }
            for (aid in pendingAnchorIds) {
                if (aid !in anchors) anchors[aid] = targetIdx
            }
            pendingAnchorIds.clear()
        }

        if (currentGlyphs.isNotEmpty() || currentImages.isNotEmpty()) {
            pages.add(Page(currentGlyphs, currentImages))
        }
        if (pages.isEmpty()) {
            pages.add(Page(emptyList(), emptyList()))
        }
        // 最終ページ以降を指していたアンカーを最終ページに丸める
        if (anchors.isNotEmpty()) {
            val lastIdx = pages.size - 1
            val fixed = HashMap<String, Int>(anchors.size)
            for ((k, v) in anchors) fixed[k] = v.coerceAtMost(lastIdx).coerceAtLeast(0)
            return LayoutResult(pages, fixed)
        }
        return LayoutResult(pages, emptyMap())
    }

    /**
     * 見出しレベルに対するフォントサイズ倍率。
     *   h1 : 1.6倍  (巻頭・章タイトル)
     *   h2 : 1.4倍  (章タイトル・節タイトル)
     *   h3 : 1.25倍 (節タイトル)
     *   h4〜h6 : 1.15倍 (小見出し)
     *
     * コラム幅は固定なので倍率を上げすぎると左右に食み出すが、
     * 隣接カラムとのアキ (columnGapRatio + rubySize) に収まる範囲を経験的に選ぶ。
     */
    private fun headingScale(level: Int): Float = when (level.coerceIn(1, 6)) {
        1 -> 1.6f
        2 -> 1.4f
        3 -> 1.25f
        else -> 1.15f
    }

    /**
     * 半角 → 全角への縦書き向け正規化。
     *
     *   0-9           -> ０-９  (U+FF10-FF19)
     *   A-Z / a-z     -> Ａ-Ｚ / ａ-ｚ  (U+FF21-FF3A / U+FF41-FF5A)
     *     半角のままだと [needsRotation] で 90° 回転し、縦組みで横倒しに見える。
     *     全角英字は vert で正立しやすい。
     *   ! ? %         -> 全角約物 (! ? %)
     */
    private fun normalizeForVertical(ch: Char): Char {
        val code = ch.code
        return when (code) {
            in 0x30..0x39 -> (code - 0x30 + 0xFF10).toChar()   // 0-9 → ０-９
            in 0x41..0x5A -> (code - 0x41 + 0xFF21).toChar()   // A-Z → Ａ-Ｚ
            in 0x61..0x7A -> (code - 0x61 + 0xFF41).toChar()   // a-z → ａ-ｚ
            0x21 -> '！'  // !
            0x3F -> '？'  // ?
            0x25 -> '％'  // %
            else -> ch
        }
    }

    /**
     * 縦書き時に90度回転して描画すべき文字か判定する。
     *   - [normalizeForVertical] 後も残る ASCII 記号・半角カナ → 回転
     *   - 英字・数字は正規化で全角化するため通常ここに来ない
     *   - 半角カタカナ → 回転 (そもそも縦書きでは全角推奨)
     *   - 全角・CJK・かな → 回転しない (本来の縦書き字形で描画)
     *   - 三点リーダ・二点リーダ・ダッシュ・波ダッシュ等、
     *     「横並び前提のグリフだが縦書きでは縦並びにすべき約物」 → 回転
     *     (Noto Serif CJK JP 等のフォントに vert 置換が用意されていない
     *      ことがあり、フォント任せでは横のまま描画されるため明示指定)
     *
     * [cssClass] は該当文字を包む直近の class (空白区切り複数可, lowercase)。
     * この文字列中のいずれかの class が [textOrientationClasses] で
     * SIDEWAYS / UPRIGHT を持つ場合、CSS が既に向きを指示しているため
     * **Canvas 回転しない**。これにより:
     *   - 素の vertical-rl (Camp A):
     *     静的リストで Canvas 90° 回転。描画時は vert を外す
     *     （VerticalEpubView.drawGlyphCore）→ vert+Canvas 二重回転を回避
     *   - 明示 text-orientation: sideways/upright (Camp B):
     *     CSS に従い Canvas 回転しない → CSS 向き + Canvas の二重を回避
     * を同じ書籍内・同じ文字コードで切り替えられる。
     */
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
}
