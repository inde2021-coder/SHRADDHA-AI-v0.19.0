package `in`.shraddha.ai.operator.website

import org.junit.Assert.assertFalse
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class AkkpsLocalCommonFieldMemoryTest {
    @Test
    fun onlyStableAdministrativeDefaultsAreReusable() {
        assertTrue(AkkpsLocalCommonFieldMemory.isReusableCommonField("District"))
        assertTrue(AkkpsLocalCommonFieldMemory.isReusableCommonField("जिला"))
        assertTrue(AkkpsLocalCommonFieldMemory.isReusableCommonField("Block"))
        assertTrue(AkkpsLocalCommonFieldMemory.isReusableCommonField("तहसील"))
        assertFalse(AkkpsLocalCommonFieldMemory.isReusableCommonField("Farmer Name"))
        assertFalse(AkkpsLocalCommonFieldMemory.isReusableCommonField("Phone Number"))
        assertFalse(AkkpsLocalCommonFieldMemory.isReusableCommonField("Survey Number"))
        assertFalse(AkkpsLocalCommonFieldMemory.isReusableCommonField("Area"))
    }

    @Test
    fun backupAcceptsOnlyBoundedAdministrativeDefaults() {
        val valid = JSONObject()
            .put("district", "Jabalpur")
            .put("block", "Panagar")
            .put("तहसील", "Panagar")
        assertTrue(AkkpsLocalCommonFieldMemory.validateBackup(valid).isSuccess)
    }

    @Test
    fun backupRejectsPersonalFieldsAndDuplicateNormalizedLabels() {
        val personal = JSONObject().put("Farmer Name", "Example")
        val duplicate = JSONObject().put("District", "Jabalpur").put("district", "Sihora")
        val oversized = JSONObject().put("district", "x".repeat(101))
        assertTrue(AkkpsLocalCommonFieldMemory.validateBackup(personal).isFailure)
        assertTrue(AkkpsLocalCommonFieldMemory.validateBackup(duplicate).isFailure)
        assertTrue(AkkpsLocalCommonFieldMemory.validateBackup(oversized).isFailure)
    }

    @Test
    fun normalizationHandlesHindiAndPunctuation() {
        assertTrue(
            AkkpsLocalCommonFieldMemory.isReusableCommonField("  जिला  ")
        )
        assertTrue(
            AkkpsLocalCommonFieldMemory.isReusableCommonField("विकास-खंड")
        )
    }
}
