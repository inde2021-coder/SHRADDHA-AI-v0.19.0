package `in`.shraddha.ai.cad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class CadProjectCodecTest {
    private fun sample(): CadMesh = Cad3dExport.createBox("Storage Box", 40.0, 30.0, 20.0).getOrThrow()

    @Test fun meshRoundTripsThroughVersionedProjectJson() {
        val mesh = sample()
        val decoded = CadProjectCodec.decode(CadProjectCodec.encode(mesh).getOrThrow()).getOrThrow()
        assertEquals(mesh, decoded)
    }

    @Test fun rejectsUnsupportedVersionAndOversizedDocument() {
        assertFalse(CadProjectCodec.decode("""{"schemaVersion":8}""").isSuccess)
        assertFalse(CadProjectCodec.decode("x".repeat(16 * 1024 * 1024 + 1)).isSuccess)
    }

    @Test fun rejectsOutOfRangeFaceIndicesAndDegenerateGeometry() {
        val valid = CadProjectCodec.encode(sample()).getOrThrow()
        val json = JSONObject(valid)
        json.getJSONArray("triangles").put(0, JSONArray().put(0).put(1).put(999999))
        assertTrue(CadProjectCodec.decode(json.toString()).isFailure)
    }
    @Test fun materialPropertiesAndPerFaceAssignmentsRoundTrip() {
        val base = sample()
        val materials = listOf(
            CadMaterial("Oak", 0xFF8B5A2BL, metallic = 0.0, roughness = 0.82),
            CadMaterial("Steel", 0xFF9AA6B2L, metallic = 0.9, roughness = 0.24)
        )
        val mesh = base.copy(
            materials = materials,
            faceMaterialIndices = base.triangles.indices.map { if (it % 2 == 0) 0 else 1 }
        )
        val decoded = CadProjectCodec.decode(CadProjectCodec.encode(mesh).getOrThrow()).getOrThrow()
        assertEquals(mesh, decoded)
    }

    @Test fun readsLegacyVersionOneProjectsWithoutMaterialMetadata() {
        val base = sample()
        val legacy = JSONObject().put("schemaVersion", 1).put("name", base.name)
            .put("vertices", JSONArray().apply {
                base.vertices.forEach { put(JSONArray().put(it.x).put(it.y).put(it.z)) }
            }).put("triangles", JSONArray().apply {
                base.triangles.forEach { put(JSONArray().put(it.a).put(it.b).put(it.c)) }
            }).toString()
        val decoded = CadProjectCodec.decode(legacy).getOrThrow()
        assertEquals(base, decoded)
        assertTrue(decoded.materials.isEmpty())
        assertTrue(decoded.faceMaterialIndices.isEmpty())
    }

    @Test fun rejectsInvalidMaterialValuesAndFaceAssignments() {
        val base = sample()
        assertTrue(CadProjectCodec.encode(base.copy(materials = listOf(
            CadMaterial("Bad", metallic = 1.5)
        ))).isFailure)
        assertTrue(CadProjectCodec.encode(base.copy(
            materials = listOf(CadMaterial("Only")),
            faceMaterialIndices = listOf(7)
        )).isFailure)
    }

}
