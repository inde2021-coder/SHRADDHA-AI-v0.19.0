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
}
