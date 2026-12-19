package app.calm.maps.core.search

import kotlin.test.Test
import kotlin.test.assertEquals

class VoiceQueryTest {
    private fun clean(heard: String, known: Set<String> = emptySet()) = VoiceQuery.clean(heard) { it in known }

    @Test
    fun lowerCasesAndDropsSentencePunctuation() {
        assertEquals("coffee newtown", clean("  Coffee, Newtown. "))
    }

    @Test
    fun dropsFillerWordsAndTheSpokenCommand() {
        assertEquals("servo", clean("um find me a servo"))
        assertEquals("chemist warehouse", clean("Okay, take me to uh Chemist Warehouse please"))
        assertEquals("marlowe and finch", clean("search for marlowe and finch"))
    }

    @Test
    fun aSpokenAddressBecomesTheTypedForm() {
        assertEquals("3/12 smith st", clean("three slash twelve smith street"))
        assertEquals("12 smith st newtown", clean("twelve smith street newtown"))
        assertEquals("unit 4 21 king st", clean("unit four twenty one king street"))
        assertEquals("105 high st", clean("number one hundred and five high street"))
        assertEquals("312 chapel st", clean("three twelve chapel street"))
    }

    @Test
    fun numberWordsInNamesStayWords() {
        assertEquals("five dock", clean("five dock"))
        assertEquals("seven eleven newtown", clean("seven eleven newtown"))
        assertEquals("bottle o", clean("bottle o"))
    }

    @Test
    fun aKnownNameHeardAsTwoWordsIsJoined() {
        val known = setOf("chadstone", "bunnings")
        assertEquals("coffee chadstone", clean("coffee chad stone", known))
        assertEquals("bunnings frankston", clean("bun nings frankston", known))
        assertEquals("red hill", clean("red hill", known))
    }
}
