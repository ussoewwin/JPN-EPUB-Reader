package com.jpnepub.reader.vrender

/**
 * EPUBチャプターから抽出した「意味のあるコンテンツ単位」。
 * XHTML のタグ・スタイルを剥がし、組版に必要な情報だけ保持する。
 *
 * VerticalLayoutEngine はこのリストを受け取って各文字の物理ピクセル位置を
 * 事前計算し、VerticalEpubView が Canvas に描画する。
 */
sealed class ContentNode {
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

    /** ルビ: base の文字列に対し、ruby の文字列を振る。 */
    data class Ruby(val base: String, val ruby: String) : ContentNode()

    /**
     * 画像。chapterDir基準で解決済みの絶対パス。resources から引ける前提。
     * cssClass は <img class="..."> の値そのまま。日本の電子書籍は
     * `gaiji` / `gaiji-line` / `gaiji-wide` 等の class で「文字相当の外字」と
     * 「ページ図版」を区別している事が多いため、レイアウト判定に使う。
     */
    data class Image(
        val src: String,
        val cssClass: String = "",
        /** 直近の祖先 [div]/[section] の class。figure ラッパー判定に使う。 */
        val wrapperClass: String = "",
        /** <p> 内で直前に地の文があり、行内に挿入された画像か。 */
        val inlineInText: Boolean = false,
    ) : ContentNode()

    /** 段落区切り (新しい行=縦書きでは新しいカラムを開始、行頭字下げあり)。 */
    object ParaBreak : ContentNode()

    /** 明示的な改行 <br> (字下げなしで次カラム)。 */
    object LineBreak : ContentNode()

    /**
     * 強制改ページ。現在ページを確定して次ページの先頭から以降のコンテンツを流す。
     * 主に見出し (章タイトル・節タイトル) の直前に挿入し、本文と見出しが
     * 同一ページに混在しないようにする。
     * なお、チャプター先頭やまだ1文字も出していない状態では無視される
     * (空ページを作らないため)。
     */
    object PageBreak : ContentNode()

    /**
     * 見出し。<h1>〜<h6> 由来。
     * level は 1 (最上位) 〜 6 (最下位)。
     * 旧字 (gaiji) 等のインライン画像を文字と混在で含められるよう、
     * テキスト断片と画像断片の列で持つ。
     * レイアウト時は本文より大きく・太字で描画され、前後にページ/段落区切りが付く。
     */
    data class Heading(val parts: List<HeadingPart>, val level: Int) : ContentNode()

    /** 見出し内の構成要素 (文字列 / 外字画像)。 */
    sealed class HeadingPart {
        data class Text(val text: String) : HeadingPart()
        data class Image(val src: String) : HeadingPart()
    }

    /**
     * アンカー (`<foo id="...">` の id) を指すマーカー。
     * 組版上は 0 幅で、直後に続くコンテンツが載るページを記録するために使う。
     * `VerticalLayoutEngine.layout()` はアンカー id → ページ番号の
     * マップを返し、`#fragment` 付きリンクから該当ページに直接ジャンプできる。
     */
    data class Anchor(val id: String) : ContentNode()
}
