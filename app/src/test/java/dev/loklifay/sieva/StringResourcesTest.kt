package dev.loklifay.sieva

import dev.loklifay.sieva.ui.screens.settings.AppLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.assertDoesNotThrow
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every translation matches the English entries, format arguments and plural categories, and
 * `locales_config.xml` lists exactly the translated languages. Reads the resource files directly.
 */
class StringResourcesTest {

    private val res = File("src/main/res")

    private sealed interface Entry {
        data class Text(val value: String) : Entry
        data class Plural(val items: Map<String, String>) : Entry
    }

    private fun load(file: File): Map<String, Entry> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val entries = LinkedHashMap<String, Entry>()
        root.childElements().forEach { element ->
            val name = element.getAttribute("name")
            when (element.tagName) {
                "string" -> entries[name] = Entry.Text(element.textContent)
                "plurals" -> entries[name] = Entry.Plural(
                    element.childElements().associate { it.getAttribute("quantity") to it.textContent },
                )
            }
        }
        return entries
    }

    private fun Element.childElements(): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

    private fun arguments(text: String): List<String> = FORMAT_ARGUMENT.findAll(text).map { it.value }.sorted().toList()

    private fun sampleArguments(text: String): Array<Any> {
        val types = FORMAT_ARGUMENT.findAll(text).associate { it.groupValues[1].toInt() to it.groupValues[2] }
        return (1..(types.keys.maxOrNull() ?: 0)).map { index ->
            when (types[index]) {
                "s" -> "text"
                "d" -> 1
                else -> error("argument %$index is missing in \"$text\"")
            }
        }.toTypedArray()
    }

    private fun translations(): List<File> = res.listFiles { dir -> dir.name.startsWith("values-") }.orEmpty()
        .map { File(it, "strings.xml") }
        .filter { it.isFile }
        .sortedBy { it.qualifier() }

    private fun File.qualifier(): String = requireNotNull(parentFile).name.removePrefix("values-")

    @TestFactory
    fun `each translation mirrors the English entries`(): List<DynamicTest> {
        val base = load(File(res, "values/strings.xml"))
        return translations().map { file ->
            DynamicTest.dynamicTest(file.qualifier()) {
                val language = file.qualifier()
                val translated = load(file)
                assertEquals(base.keys.toList(), translated.keys.toList(), "$language: names or their order differ")
                val categories = PLURAL_CATEGORIES[language]
                    ?: error("$language: no plural categories listed in this test")
                base.forEach { (name, entry) ->
                    when (entry) {
                        is Entry.Text -> {
                            val text = (translated[name] as Entry.Text).value
                            assertTrue(text.isNotBlank(), "$language/$name is empty")
                            assertEquals(arguments(entry.value), arguments(text), "$language/$name arguments")
                        }
                        is Entry.Plural -> {
                            val items = (translated[name] as Entry.Plural).items
                            assertEquals(categories, items.keys, "$language/$name plural categories")
                            val expected = arguments(entry.items.getValue("other"))
                            items.forEach { (quantity, text) ->
                                assertEquals(expected, arguments(text), "$language/$name/$quantity arguments")
                            }
                        }
                    }
                }
            }
        }
    }

    @TestFactory
    fun `each string formats with the English argument types`(): List<DynamicTest> {
        val base = load(File(res, "values/strings.xml"))
        val files = listOf("en" to File(res, "values/strings.xml")) + translations().map { it.qualifier() to it }
        return files.map { (language, file) ->
            DynamicTest.dynamicTest(language) {
                val locale = Locale.forLanguageTag(language)
                load(file).forEach { (name, entry) ->
                    val items = when (entry) {
                        is Entry.Text -> mapOf(name to entry.value)
                        is Entry.Plural -> entry.items.mapKeys { (quantity, _) -> "$name/$quantity" }
                    }
                    val english = when (val baseEntry = base.getValue(name)) {
                        is Entry.Text -> baseEntry.value
                        is Entry.Plural -> baseEntry.items.getValue("other")
                    }
                    val arguments = sampleArguments(english)
                    items.forEach { (key, text) ->
                        assertDoesNotThrow("$language/$key: \"$text\" does not format") {
                            String.format(locale, text, *arguments)
                        }
                        val stray = text.replace("%%", "").replace(FORMAT_ARGUMENT, "")
                        assertTrue('%' !in stray, "$language/$key: unescaped % in \"$text\"")
                    }
                }
            }
        }
    }

    @Test
    fun `the system language picker offers exactly the translated languages`() {
        val config = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(res, "xml/locales_config.xml")).documentElement
        val offered = config.childElements()
            .map { it.getAttribute("android:name") }
            .map { tag -> QUALIFIER_FOR_TAG[tag] ?: tag }
            .toSet()
        val translated = translations().map { it.qualifier() }.toSet() + "en"
        assertEquals(translated, offered)
    }

    @Test
    fun `the in-app language sheet offers exactly the system picker's languages`() {
        val config = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(res, "xml/locales_config.xml")).documentElement
        val configured = config.childElements().map { it.getAttribute("android:name") }.toSet()
        val inSheet = AppLanguage.entries.mapNotNull { it.tag }
        assertEquals(inSheet.size, inSheet.toSet().size, "a language is listed twice")
        assertEquals(configured, inSheet.toSet())
    }

    private companion object {
        val FORMAT_ARGUMENT = Regex("""%(\d+)\$([sd])""")

        // CLDR cardinal categories, which Android's getQuantityString selects from.
        val PLURAL_CATEGORIES: Map<String, Set<String>> = mapOf(
            "ar" to setOf("zero", "one", "two", "few", "many", "other"),
            "de" to setOf("one", "other"),
            "es" to setOf("one", "many", "other"),
            "fa" to setOf("one", "other"),
            "fr" to setOf("one", "many", "other"),
            "hi" to setOf("one", "other"),
            "in" to setOf("other"),
            "ja" to setOf("other"),
            "ko" to setOf("other"),
            "my" to setOf("other"),
            "pl" to setOf("one", "few", "many", "other"),
            "pt" to setOf("one", "many", "other"),
            "ru" to setOf("one", "few", "many", "other"),
            "tr" to setOf("one", "other"),
            "uk" to setOf("one", "few", "many", "other"),
            "ur" to setOf("one", "other"),
            "vi" to setOf("other"),
            "zh" to setOf("other"),
        )

        // locales_config uses BCP-47 tags, the resource folders Android qualifiers.
        val QUALIFIER_FOR_TAG = mapOf("id" to "in", "pt-PT" to "pt", "zh-Hans" to "zh")
    }
}
