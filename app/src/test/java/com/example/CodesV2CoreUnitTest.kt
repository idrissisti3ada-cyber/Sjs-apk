package com.example

import com.example.crypto.KeyValidationResult
import com.example.crypto.LicenseKeyEngine
import com.example.engine.CodeExtractor
import com.example.engine.PageDistributionPlanner
import com.example.model.CodeMode
import com.example.model.FloatingTabUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodesV2CoreUnitTest {

    @Test
    fun adminKey_alwaysValidatesAndNeverBlocked() {
        val res = LicenseKeyEngine.validateKey("  Idriss.2008  ", setOf("ADMIN"))
        assertTrue(res is KeyValidationResult.AdminSuccess)

        val wrongCase = LicenseKeyEngine.validateKey("idriss.2008", emptySet())
        assertTrue(wrongCase is KeyValidationResult.Error)
    }

    @Test
    fun userKey_generatesValidHmacAndEnforcesOneTimeUse() {
        val generated = LicenseKeyEngine.generateUserKey(3600L)
        assertTrue(generated.formattedKey.startsWith("MCH-"))
        assertEquals(33, generated.formattedKey.length)

        val valid = LicenseKeyEngine.validateKey(generated.formattedKey.lowercase(), emptySet())
        assertTrue(valid is KeyValidationResult.UserSuccess)
        val userSuccess = valid as KeyValidationResult.UserSuccess
        assertEquals(3600L, userSuccess.durationSeconds)
        assertEquals(generated.keyId, userSuccess.keyId)

        val reused = LicenseKeyEngine.validateKey(generated.formattedKey, setOf(userSuccess.keyId))
        assertTrue(reused is KeyValidationResult.Error)
        assertEquals("This key was already used", (reused as KeyValidationResult.Error).message)
    }

    @Test
    fun codeExtractor_myCodeG7f_cleansAndSplitsProperly() {
        val raw = """
            1. 1234-5678-9012-3456
            2) 9876 5432 1098 765
            https://shop2game.com/1234567890123456
            14:32
            11112222
            33334444
            Phone: 0612345678
            Another 5555666677778888
        """.trimIndent()

        val extracted = CodeExtractor.extract(raw, CodeMode.MYCODE_G7F)
        assertEquals(
            listOf(
                "1234567890123456",
                "987654321098765",
                "1111222233334444",
                "5555666677778888"
            ),
            extracted
        )
    }

    @Test
    fun codeExtractor_garenaCode_cleansAndRejectsPlainWordsAndPhones() {
        val raw = """
            CONFIRMATION
            061234567890
            1. SH19.JD73.HDOS
            5- AB12 ;#(' CD34 EF56
            https://reward.ff.garena.com/AB12CD34EF56
            14:55
            Code: XY98
            ZT76
            QP54
        """.trimIndent()

        val extracted = CodeExtractor.extract(raw, CodeMode.GARENA_CODE)
        assertEquals(
            listOf(
                "SH19JD73HDOS",
                "AB12CD34EF56",
                "XY98ZT76QP54"
            ),
            extracted
        )
    }

    @Test
    fun pageDistributionPlanner_distributesAndRoundRobins() {
        val tabs = listOf(
            FloatingTabUiState(1, "https://shop2game.com/1", "S1", false, false),
            FloatingTabUiState(2, "https://reward.ff.garena.com", "G1", false, false),
            FloatingTabUiState(3, "https://shop2game.com/2", "S2", true, false)
        )

        val multiPlan = PageDistributionPlanner.planDistribution(
            codes = listOf("1111222233334444", "5555666677778888", "9999000011112222"),
            tabs = tabs,
            mode = CodeMode.MYCODE_G7F,
            lastProcessedPageId = null
        )
        assertEquals(2, multiPlan.assignments.size)
        assertEquals(1, multiPlan.assignments[0].pageId)
        assertEquals(3, multiPlan.assignments[1].pageId)

        val rr1 = PageDistributionPlanner.planDistribution(
            codes = listOf("1111222233334444"),
            tabs = tabs,
            mode = CodeMode.MYCODE_G7F,
            lastProcessedPageId = 1
        )
        assertEquals(3, rr1.assignments.first().pageId)

        val rr2 = PageDistributionPlanner.planDistribution(
            codes = listOf("5555666677778888"),
            tabs = tabs,
            mode = CodeMode.MYCODE_G7F,
            lastProcessedPageId = 3
        )
        assertEquals(1, rr2.assignments.first().pageId)
    }
}
