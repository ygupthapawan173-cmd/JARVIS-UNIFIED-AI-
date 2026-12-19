package com.jarvis.assistant.util

import org.junit.Assert.*
import org.junit.Test

class FallbackResultsTest {
    @Test fun acceptsReorderedAttributesAndTeluguSnippets() {
        val html = """
            <a href='/l/?uddg=https%3A%2F%2Fexample.org%2Fpage%3Fa%3D1%26b%3D2&amp;rut=x' class='link result__a'>తెలుగు &amp; వార్తలు</a>
            <div class="result__snippet"><b>తాజా</b> సమాచారం</div>
            <a class="result__a" href="//example.net/news">News</a>
            <a href="https://example.net/news" class="result__snippet">Second</a>
        """
        val hits = FallbackResults.parse(html)
        assertEquals(2, hits.size)
        assertEquals(FallbackResults.Hit("తెలుగు & వార్తలు", "https://example.org/page?a=1&b=2", "తాజా సమాచారం"), hits.first())
        assertEquals(FallbackResults.Hit("News", "https://example.net/news", "Second"), hits.last())
    }

    @Test fun decodesNumericTeluguReferencesOnceAndKeepsInvalidReferencesLiteral() {
        val html = """
            <a class="result__a" href="https://example.org/">&#x0C24;&#x0C46;&#x0C32;&#x0C41;&#x0C17;&#x0C41; &#128512;</a>
            <div class="result__snippet">&#39; &amp;#65; &#38;amp; &#xD800; &#x110000; &#0;</div>
        """
        val hit = FallbackResults.parse(html).single()
        assertEquals("తెలుగు 😀", hit.title)
        assertEquals("' &#65; &amp; &#xD800; &#x110000; &#0;", hit.snippet)
    }

    @Test fun duplicateAndInvalidUrlsDoNotStealSnippets() {
        val html = """
            <a class="result__a" href="https://example.org/?uddg=test">Good</a>
            <a class="result__a" href="https://example.org/?uddg=test">Duplicate</a>
            <a class="result__snippet">Wrong</a>
            <a class="result__a" href="/l/?uddg=javascript%3Aalert">Bad</a>
            <a class="result__a" href="https://user@example.com/">Bad</a>
            <a class="result__a" href="https://duckduckgo.com/">Bad</a>
            <a class="result__a" href="https://duckduckgo.com/l/?uddg=%ZZ">Bad</a>
        """
        assertEquals(FallbackResults.Hit("Good", "https://example.org/?uddg=test"), FallbackResults.parse(html).single())
    }

    @Test fun keepsSixDistinctResultsWithTheirOwnSnippets() {
        val html = (1..12).joinToString("") {
            """<a href="https://example.org/$it" class="result__a">$it</a><a class="result__snippet">item $it</a>"""
        }
        val hits = FallbackResults.parse(html)
        assertEquals(6, hits.size)
        assertEquals("item 6", hits.last().snippet)
        assertTrue(FallbackResults.parse("<html>no results</html>").isEmpty())
    }
}
