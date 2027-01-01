package io.github.bookcaseballpen.vibecodingbuddy.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextScoreTest {
    @Test
    fun cutsTextIntoHanCharactersAndLowerCaseWords() {
        assertEquals(listOf("打", "开", "vs", "code"), TextScore.tokens("打开 VS Code！"))
        assertEquals(listOf("don't", "stop"), TextScore.tokens("Don't, stop."))
        assertEquals(listOf("3", "点"), TextScore.tokens("3点"))
        assertEquals(listOf("用", "typescript", "写"), TextScore.tokens("用TypeScript写"))
        assertEquals(emptyList<String>(), TextScore.tokens("，。 !?"))
        assertEquals(emptyList<String>(), TextScore.tokens(""))
    }

    @Test
    fun aHanCharacterOutsideTheBasicPlaneIsOneToken() {
        assertEquals(listOf("𠀀", "好"), TextScore.tokens("𠀀好"))
    }

    @Test
    fun chineseIsScoredPerCharacter() {
        assertEquals(0.0, TextScore.errorRate("打开记事本。", "打开记事本"), 1e-9)
        assertEquals(0.2, TextScore.errorRate("打开记事本", "打开计事本"), 1e-9) // one substitution in five
        assertEquals(0.2, TextScore.errorRate("打开记事本", "打开记本"), 1e-9) // one deletion
        assertEquals(0.25, TextScore.errorRate("打开记本", "打开记事本"), 1e-9) // one insertion over four
    }

    @Test
    fun englishIsScoredPerWordWithoutCase() {
        assertEquals(0.25, TextScore.errorRate("Open the terminal now.", "open a terminal now"), 1e-9)
        assertEquals(0.0, TextScore.errorRate("Save File", "save file"), 1e-9)
        assertEquals(2.0 / 3, TextScore.errorRate("user name here", "username here"), 1e-9) // two words became one: a substitution and a deletion
    }

    @Test
    fun aMixedTextCountsEachHanCharacterAndEachLatinWord() {
        // 用 typescript 重 写 is four units; "Type script" for "TypeScript" is a substitution and an insertion.
        assertEquals(0.5, TextScore.errorRate("用 TypeScript 重写", "用 Type script 重写"), 1e-9)
    }

    @Test
    fun digitWritingCountsAsAnError() {
        // The benchmark references use the writing the app's digit rule produces, so 三 for 3 is a miss.
        assertEquals(0.5, TextScore.errorRate("3点", "三点"), 1e-9)
        assertEquals(0.0, TextScore.errorRate("3点", "3点"), 1e-9)
    }

    @Test
    fun emptyReferenceAndHypothesis() {
        assertEquals(0.0, TextScore.errorRate("", ""), 1e-9)
        assertEquals(0.0, TextScore.errorRate("。", "，"), 1e-9) // both cut to nothing
        assertEquals(1.0, TextScore.errorRate("", "noise"), 1e-9)
        assertEquals(1.0, TextScore.errorRate("Stop", ""), 1e-9)
    }

    @Test
    fun theRateCanPassOneWithInsertions() {
        assertEquals(3.0, TextScore.errorRate("ok", "ok ok ok ok"), 1e-9)
        assertTrue(TextScore.errorRate("ok", "a b c") > 1.0)
    }

    @Test
    fun distanceIsLevenshteinOverTokens() {
        assertEquals(2, TextScore.distance(listOf("a", "b", "c"), listOf("b", "c", "d")))
        assertEquals(0, TextScore.distance(emptyList(), emptyList()))
        assertEquals(3, TextScore.distance(listOf("a", "b", "c"), emptyList()))
        assertEquals(2, TextScore.distance(emptyList(), listOf("a", "b")))
        assertEquals(1, TextScore.distance(listOf("a", "b"), listOf("a", "c")))
        assertEquals(2, TextScore.distance(listOf("a", "b"), listOf("b", "a"))) // no transposition shortcut
    }
}
