package `in`.shraddha.ai.operator.website

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AkkpsPageInventoryTest {
    @Test
    fun aiMappingPayloadContainsOnlyModuleAndSafeFieldLabels() {
        val fields = JSONArray()
            .put(JSONObject().put("label", "Farmer Name").put("name", "farmer_123")
                .put("id", "record_987").put("value", "Ram Sharma").put("required", true)
                .put("tag", "input").put("type", "text"))
            .put(JSONObject().put("label", "Password").put("value", "do-not-send")
                .put("required", false).put("tag", "input").put("type", "password"))
            .put(JSONObject().put("label", "Village").put("value", "Jabalpur")
                .put("required", false).put("tag", "input").put("type", "text"))

        val payload = AkkpsPageInventory.aiMappingPage("farmers", fields)
        val safeFields = payload.optJSONArray("fields") ?: JSONArray()
        assertEquals("FARMERS", payload.optString("title"))
        assertEquals(2, safeFields.length())
        assertFalse(payload.toString().contains("Ram Sharma"))
        assertFalse(payload.toString().contains("Jabalpur"))
        assertFalse(payload.toString().contains("farmer_123"))
        assertFalse(payload.toString().contains("record_987"))
        assertFalse(payload.toString().contains("do-not-send"))
        assertFalse(payload.toString().contains("value"))
        assertTrue(safeFields.optJSONObject(0)?.has("label") == true)
        assertFalse(safeFields.optJSONObject(0)?.has("name") == true)
    }

    @Test
    fun formActionPathsAreStoredWithoutQueriesOrRecordIdentifiers() {
        val safeForms = AkkpsPageInventory.safeForms(
            JSONArray().put(
                JSONObject()
                    .put("index", 0)
                    .put("method", "POST")
                    .put("path", "/runner/farmers/123456?token=private-value")
                    .put("fieldCount", 4)
            )
        )
        val form = safeForms.optJSONObject(0)
        assertEquals("/runner/farmers/:id", form?.optString("path"))
        assertFalse(safeForms.toString().contains("private-value"))
        assertEquals("POST", form?.optString("method"))
    }

    @Test
    fun summaryContainsOnlyStructureCountsAndModuleTitle() {
        val page = JSONObject()
            .put("title", "FARMERS")
            .put("modules", JSONArray().put(JSONObject().put("label", "Farmers").put("path", "/runner/farmers")))
            .put("actions", JSONArray().put(JSONObject().put("label", "Create")))
            .put("forms", JSONArray().put(JSONObject().put("index", 0)))
            .put("tables", JSONArray().put(JSONObject().put("index", 0)))
            .put("fieldLabels", JSONArray()
                .put(JSONObject().put("label", "Farmer Name").put("required", true))
                .put(JSONObject().put("label", "Village").put("required", false)))

        val summary = AkkpsPageInventory.summary(page)
        assertTrue(summary.contains("FARMERS"))
        assertTrue(summary.contains("Modules: 1"))
        assertTrue(summary.contains("Forms: 1"))
        assertTrue(summary.contains("Tables: 1"))
        assertTrue(summary.contains("Visible fields: 2"))
        assertTrue(summary.contains("Required: 1"))
        assertFalse(summary.contains("Ram"))
    }
    @Test
    fun persistedFieldInventoryExcludesCredentialPaymentAndDocumentControls() {
        val fields = JSONArray()
            .put(JSONObject().put("label", "Farmer Name").put("type", "text").put("tag", "input"))
            .put(JSONObject().put("label", "Password").put("type", "password").put("tag", "input"))
            .put(JSONObject().put("label", "Bank Account Number").put("type", "text").put("tag", "input"))
            .put(JSONObject().put("label", "Identity Document").put("type", "file").put("tag", "input"))
            .put(JSONObject().put("label", "Village").put("type", "text").put("tag", "input"))

        val safe = AkkpsPageInventory.safeFieldLabels(fields)
        assertEquals(2, safe.length())
        assertTrue(safe.toString().contains("Farmer Name"))
        assertTrue(safe.toString().contains("Village"))
        assertFalse(safe.toString().contains("Password"))
        assertFalse(safe.toString().contains("Bank Account"))
        assertFalse(safe.toString().contains("Identity Document"))
    }

    @Test
    fun personalIdentifierLabelsNeverEnterPersistedInventoryOrAiMapping() {
        val labels = listOf(
            "Aadhaar Number", "Aadhaar Front", "PAN Number", "Farmer ID",
            "Phone Number", "Mobile Number", "National ID", "आधार नंबर",
            "मोबाइल नंबर", "किसान आईडी"
        )
        val fields = JSONArray()
        labels.forEach { label ->
            fields.put(JSONObject().put("label", label).put("type", "text").put("tag", "input"))
        }
        fields.put(JSONObject().put("label", "Village").put("type", "text").put("tag", "input"))

        val persisted = AkkpsPageInventory.safeFieldLabels(fields)
        val aiPayload = AkkpsPageInventory.aiMappingPage("farmers", fields)
        assertEquals(1, persisted.length())
        assertEquals("Village", persisted.optJSONObject(0)?.optString("label"))
        assertEquals(1, aiPayload.optJSONArray("fields")?.length())
        assertFalse(persisted.toString().contains("Aadhaar"))
        assertFalse(persisted.toString().contains("Phone"))
        assertFalse(aiPayload.toString().contains("आधार"))
        assertFalse(aiPayload.toString().contains("मोबाइल"))
    }
}
