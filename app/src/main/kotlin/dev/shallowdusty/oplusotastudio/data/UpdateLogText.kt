package dev.shallowdusty.oplusotastudio.data

import androidx.core.text.HtmlCompat

// HtmlCompat renders markup without executing it, but otherwise exposes raw CSS and JavaScript as text.
private val nonContent = Regex(
    """<!--.*?(?:-->|$)|<(head|script|style|template)\b[^>]*>.*?(?:</\1\s*>|$)""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private val templateTitle = Regex("""(?m)^\s*###TITLE\d+###\s*$""", RegexOption.IGNORE_CASE)
private val descriptionTag = Regex("""<(/?)d[td]\b[^>]*>""", RegexOption.IGNORE_CASE)

internal fun stripLogMarkup(html: String): String =
    nonContent.replace(html, "").replace(descriptionTag, "<$1p>")

internal fun updateLogText(body: String, isHtml: Boolean): String {
    if (!isHtml) return body.trim()
    val rendered = HtmlCompat.fromHtml(stripLogMarkup(body), HtmlCompat.FROM_HTML_MODE_COMPACT).toString()
    return rendered.replace(templateTitle, "")
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()
}
