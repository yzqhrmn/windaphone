package rocks.gorjan.gokixp.wp81.keyboard

import java.util.Locale

/**
 * Upper-casing that knows Turkish and Azerbaijani: there `i` capitalises to `İ` and `ı` to
 * `I`, which the root locale gets wrong (it turns `i` into `I`).
 */
object TurkicCase {
    private val TURKIC = setOf("tr", "az")

    fun locale(language: String?): Locale =
        if (language in TURKIC) Locale.forLanguageTag(language!!) else Locale.ROOT

    fun upper(text: String, language: String?): String = text.uppercase(locale(language))

    fun capitalize(text: String, language: String?): String =
        if (text.isEmpty()) text
        else upper(text.substring(0, 1), language) + text.substring(1)
}
