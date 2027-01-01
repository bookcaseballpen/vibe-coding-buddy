package io.github.bookcaseballpen.vibecodingbuddy.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class TextRulesTest {
    @Test
    fun joinsASplitCompoundTechName() {
        assertEquals("用 TypeScript 重写这个 function", TextRules.polish("用 Type script 重写这个 function"))
        assertEquals("Convert it to TypeScript.", TextRules.polish("Convert it to type script."))
        assertEquals("JavaScript and TypeScript", TextRules.polish("Java script and Typescript"))
        assertEquals("在 GitHub 上新建", TextRules.polish("在 Git hub 上新建"))
    }

    @Test
    fun aCompoundInsideAnotherWordIsLeftAlone() {
        assertEquals("prototype scripting", TextRules.polish("prototype scripting"))
        assertEquals("subtypescript", TextRules.polish("subtypescript"))
        assertEquals("digit hub", TextRules.polish("digit hub"))
    }

    @Test
    fun otherEnglishIsNotTouched() {
        assertEquals("Open the terminal and run the tests.", TextRules.polish("Open the terminal and run the tests."))
        assertEquals("在 GitHub 上新建一个 Pure Request。", TextRules.polish("在 GitHub 上新建一个 Pure Request。"))
    }

    @Test
    fun arabicDigitsStayAsTheModelWritesThem() {
        assertEquals("今天下午3点开会", TextRules.polish("今天下午3点开会"))
        assertEquals("删除第12行", TextRules.polish("删除第12行"))
    }

    @Test
    fun numeralsInsideWordsStayChinese() {
        for (s in listOf("等一下", "第一个", "两个文件", "三十个", "一二三十个", "二零二七十", "统一", "十二点", "三点")) {
            assertEquals(s, TextRules.polish(s))
        }
    }

    @Test
    fun aNumberReadOutDigitByDigitBecomesDigits() {
        assertEquals("2027年", TextRules.polish("二零二七年"))
        assertEquals("端口8080", TextRules.polish("端口八〇八〇"))
        assertEquals("代码 123 和 2027", TextRules.polish("代码 一二三 和 二零二七"))
    }

    @Test
    fun aShortRunOfNumeralsIsAQuantityNotDigits() {
        assertEquals("一二", TextRules.polish("一二"))
        assertEquals("零一", TextRules.polish("零一"))
    }

    @Test
    fun polishingTwiceChangesNothing() {
        val once = TextRules.polish("用 Type script 写二零二七年 3点")
        assertEquals(once, TextRules.polish(once))
    }
}
