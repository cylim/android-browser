package app.jrny.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every language Okapi is translated into (SPEC, "Languages") has every English string, with the
 * same placeholders, the plural forms its language needs, and nothing English lacks. The
 * per-app language screen offers exactly these languages.
 */
class LanguagesTest {
    private val res = File("src/main/res")

    /** One string or one plural form: `name`, or `name[few]` for a plural. */
    private data class Text(val name: String, val quantity: String?, val value: String, val formatted: Boolean)

    private fun read(folder: File): List<Text> =
        folder.listFiles { file -> file.name.startsWith("strings") && file.extension == "xml" }.orEmpty().sorted().flatMap { file ->
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            val children = root.childNodes
            (0 until children.length).mapNotNull { children.item(it) as? Element }.flatMap { element ->
                val name = element.getAttribute("name")
                val formatted = element.getAttribute("formatted") != "false"
                if (element.getAttribute("translatable") == "false") return@flatMap emptyList()
                when (element.tagName) {
                    "string" -> listOf(Text(name, null, element.textContent, formatted))
                    "plurals" -> element.getElementsByTagName("item").let { items ->
                        (0 until items.length).map { items.item(it) as Element }.map { Text(name, it.getAttribute("quantity"), it.textContent, formatted) }
                    }
                    else -> emptyList()
                }
            }
        }

    private val english = read(File(res, "values"))

    /** Each translated folder, by its language tag: `values-pt-rBR` is `pt-BR`, `values-in` is `id`. */
    private val languages: Map<String, List<Text>> =
        res.listFiles { file -> file.isDirectory && LANGUAGE_FOLDER.matches(file.name) }.orEmpty()
            .associate { folder ->
                val (language, region) = LANGUAGE_FOLDER.find(folder.name)!!.destructured
                val tag = (if (language == "in") "id" else language) + if (region.isEmpty()) "" else "-$region"
                tag to read(folder)
            }
            .filterValues { it.isNotEmpty() }

    private fun placeholders(text: Text): List<String> =
        if (text.formatted) PLACEHOLDER.findAll(text.value).map { it.value }.filter { it != "%%" }.sorted().toList()
        else Regex("%s").findAll(text.value).map { it.value }.toList()

    @Test
    fun everyLanguageHasEveryStringAndNoOther() {
        val names = english.map { it.name }.toSet()
        languages.forEach { (language, texts) ->
            val theirs = texts.map { it.name }.toSet()
            assertEquals("$language lacks", emptySet<String>(), names - theirs)
            assertEquals("$language has strings English lacks, or strings that aren't translated", emptySet<String>(), theirs - names)
            assertEquals("$language has a string twice", texts.size, texts.map { it.name to it.quantity }.toSet().size)
        }
    }

    @Test
    fun everyTranslationKeepsThePlaceholders() {
        val wanted = english.groupBy { it.name }.mapValues { (_, forms) -> placeholders(forms.last()) }
        languages.forEach { (language, texts) ->
            texts.forEach { text ->
                assertEquals("$language ${text.name}[${text.quantity ?: ""}]: ${text.value}", wanted[text.name], placeholders(text))
            }
        }
    }

    @Test
    fun everyPluralHasTheFormsItsLanguageNeeds() {
        languages.forEach { (language, texts) ->
            val needed = PLURAL_FORMS[language.substringBefore('-')] ?: error("No plural forms are known for $language")
            texts.filter { it.quantity != null }.groupBy { it.name }.forEach { (name, forms) ->
                assertEquals("$language $name", needed, forms.map { it.quantity }.toSet())
            }
        }
    }

    @Test
    fun noQuoteIsLostAndTheNameStays() {
        (languages + ("en" to english)).forEach { (language, texts) ->
            texts.forEach { text ->
                // Android drops a " that has no \ before it.
                assertTrue("$language ${text.name}: an unescaped quote", !Regex("""(?<!\\)"""").containsMatchIn(text.value))
            }
        }
        val named = english.filter { "Okapi" in it.value }.map { it.name to it.quantity }.toSet()
        languages.forEach { (language, texts) ->
            texts.filter { (it.name to it.quantity) in named }.forEach { text ->
                assertTrue("$language ${text.name} drops the name Okapi: ${text.value}", "Okapi" in text.value)
            }
        }
    }

    @Test
    fun noTranslationIsLongerThanItsPlace() {
        (languages + ("en" to english)).forEach { (language, texts) ->
            texts.filter { it.name in MAX_LENGTH }.forEach { text ->
                assertTrue("$language ${text.name} is longer than ${MAX_LENGTH[text.name]}: ${text.value}", text.value.length <= MAX_LENGTH.getValue(text.name))
            }
        }
    }

    @Test
    fun theLanguageScreenOffersExactlyTheTranslations() {
        val config = File(res, "xml/locales_config.xml").readText()
        val offered = Regex("""android:name="([^"]+)"""").findAll(config).map { it.groupValues[1] }.toSet()
        assertEquals(languages.keys + "en", offered)
    }

    private companion object {
        val LANGUAGE_FOLDER = Regex("""^values-([a-z]{2})(?:-r([A-Z]{2}))?$""")
        val PLACEHOLDER = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[a-zA-Z%]""")

        /** The plural forms Android picks among for whole numbers, by language (Unicode CLDR 44). */
        val PLURAL_FORMS = mapOf(
            "ar" to setOf("zero", "one", "two", "few", "many", "other"),
            "de" to setOf("one", "other"),
            "es" to setOf("one", "many", "other"),
            "fr" to setOf("one", "many", "other"),
            "hi" to setOf("one", "other"),
            "id" to setOf("other"),
            "it" to setOf("one", "many", "other"),
            "ja" to setOf("other"),
            "ko" to setOf("other"),
            "nl" to setOf("one", "other"),
            "pl" to setOf("one", "few", "many", "other"),
            "pt" to setOf("one", "many", "other"),
            "ru" to setOf("one", "few", "many", "other"),
            "tr" to setOf("one", "other"),
            "vi" to setOf("other"),
            "zh" to setOf("other"),
        )

        /**
         * Strings whose place has a known size. The launcher's shortcuts (xml/shortcuts.xml) show
         * their label on one line, and Android advises at most 25 characters for it.
         */
        val MAX_LENGTH = mapOf("new_tab" to 25, "new_private_tab" to 25)
    }
}
