package `in`.shraddha.ai.cad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class Cad3dExportTest {
    private fun triangle() = CadMesh(
        name = "Desk Model",
        vertices = listOf(
            CadVertex(0.0, 0.0, 0.0),
            CadVertex(1.0, 0.0, 0.0),
            CadVertex(0.0, 1.0, 0.0)
        ),
        triangles = listOf(CadTriangle(0, 1, 2))
    )

    @Test fun exportsObjStlAndPlyWithExpectedGeometry() {
        val mesh = triangle()
        val obj = Cad3dExport.toObj(mesh)
        val stl = Cad3dExport.toAsciiStl(mesh)
        val ply = Cad3dExport.toAsciiPly(mesh)
        assertTrue(obj.contains("v 1 0 0"))
        assertTrue(obj.contains("f 1 2 3"))
        assertTrue(stl.contains("facet normal 0 0 1"))
        assertTrue(stl.contains("endsolid Desk_Model"))
        assertTrue(ply.contains("element vertex 3"))
        assertTrue(ply.contains("element face 1"))
        assertTrue(ply.contains("3 0 1 2"))
    }

    @Test fun importsObjTrianglesQuadsAndNegativeIndices() {
        val source = """
            # simple quad with UV-style face references
            v 0 0 0
            v 1 0 0
            v 1 1 0
            v 0 1 0
            f 1/1 2/2 3/3 4/4
        """.trimIndent()
        val mesh = Cad3dExport.parseObj(source, "Imported Quad").getOrThrow()
        assertEquals(4, mesh.vertices.size)
        assertEquals(2, mesh.triangles.size)
        val negative = Cad3dExport.parseObj(
            "v 0 0 0\nv 1 0 0\nv 0 1 0\nf -3 -2 -1"
        ).getOrThrow()
        assertEquals(CadTriangle(0, 1, 2), negative.triangles.single())
    }

    @Test fun rejectsObjFacesWithOutOfRangeIndices() {
        val source = "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 4"
        assertTrue(Cad3dExport.parseObj(source).isFailure)
    }

    @Test fun rejectsObjLinesThatExceedTheParserLimit() {
        val oversized = "v " + "1".repeat(1_048_576)
        assertTrue(Cad3dExport.parseObj(oversized).isFailure)
    }

    @Test fun rejectsFacesWithExcessiveVertexListsBeforeAllocatingIndices() {
        val vertices = buildString {
            repeat(4_097) { index -> append("v ").append(index).append(" 0 0\n") }
        }
        val face = "f " + (1..4_097).joinToString(" ")
        assertTrue(Cad3dExport.parseObj(vertices + face).isFailure)
    }

    @Test fun rejectsNonFiniteCoordinatesAndInvalidFaceIndices() {
        val invalidCoordinate = triangle().copy(vertices = listOf(
            CadVertex(Double.NaN, 0.0, 0.0), CadVertex(1.0, 0.0, 0.0), CadVertex(0.0, 1.0, 0.0)
        ))
        assertTrue(Cad3dExport.validate(invalidCoordinate).isFailure)
        val invalidIndex = triangle().copy(triangles = listOf(CadTriangle(0, 1, 3)))
        assertTrue(Cad3dExport.validate(invalidIndex).isFailure)
    }

    @Test fun rejectsDegenerateAndDuplicateVertexTriangles() {
        val degenerate = triangle().copy(vertices = listOf(
            CadVertex(0.0, 0.0, 0.0), CadVertex(1.0, 1.0, 1.0), CadVertex(2.0, 2.0, 2.0)
        ))
        assertTrue(Cad3dExport.validate(degenerate).isFailure)
        val duplicate = triangle().copy(triangles = listOf(CadTriangle(0, 0, 2)))
        assertTrue(Cad3dExport.validate(duplicate).isFailure)
    }

    @Test fun writesExportInsidePrivateDirectory() {
        val directory = Files.createTempDirectory("shraddha-cad").toFile()
        try {
            val result = Cad3dExport.export(directory, triangle(), CadExportFormat.OBJ).getOrThrow()
            assertTrue(result.file.exists())
            assertEquals("obj", result.file.extension)
            assertEquals(3, result.vertexCount)
            assertEquals(1, result.triangleCount)
            assertFalse(result.file.readText().isBlank())
        } finally {
            directory.deleteRecursively()
        }
    }
    @Test fun createsParametricBoxCylinderAndSphereMeshes() {
        val box = Cad3dExport.createBox("Box", 2.0, 4.0, 6.0).getOrThrow()
        assertEquals(8, box.vertices.size)
        assertEquals(12, box.triangles.size)
        val cylinder = Cad3dExport.createCylinder("Cylinder", 1.0, 3.0, 16).getOrThrow()
        assertEquals(34, cylinder.vertices.size)
        assertEquals(64, cylinder.triangles.size)
        val cone = Cad3dExport.createCone("Cone", 1.0, 3.0, 16).getOrThrow()
        assertEquals(18, cone.vertices.size)
        assertEquals(32, cone.triangles.size)
        assertTrue(Cad3dExport.createCone("Bad", 1.0, 1.0, 4).isFailure)
        val sphere = Cad3dExport.createSphere("Sphere", 2.0, 16, 8).getOrThrow()
        assertEquals(114, sphere.vertices.size)
        assertEquals(224, sphere.triangles.size)
    }

    @Test fun measuresLiveAxisAlignedDimensionsAndCenterAfterTransforms() {
        val box = Cad3dExport.createBox("Measured", 2.0, 4.0, 6.0).getOrThrow()
        val dimensions = Cad3dExport.measure(box).getOrThrow()
        assertEquals(2.0, dimensions.width, 1.0e-9)
        assertEquals(4.0, dimensions.height, 1.0e-9)
        assertEquals(6.0, dimensions.depth, 1.0e-9)
        assertEquals(0.0, dimensions.centerX, 1.0e-9)
        assertEquals(0.0, dimensions.centerY, 1.0e-9)
        assertEquals(0.0, dimensions.centerZ, 1.0e-9)

        val moved = Cad3dExport.translate(box, 5.0, -3.0, 2.0).getOrThrow()
        val movedDimensions = Cad3dExport.measure(moved).getOrThrow()
        assertEquals(5.0, movedDimensions.centerX, 1.0e-9)
        assertEquals(-3.0, movedDimensions.centerY, 1.0e-9)
        assertEquals(2.0, movedDimensions.centerZ, 1.0e-9)
    }

    @Test fun transformsPreserveValidGeometryAndRejectInvalidScale() {
        val box = Cad3dExport.createBox("Transform", 2.0, 2.0, 2.0).getOrThrow()
        val moved = Cad3dExport.translate(box, 4.0, -2.0, 1.0).getOrThrow()
        assertEquals(3.0, moved.vertices.first().x, 1.0e-9)
        assertEquals(-3.0, moved.vertices.first().y, 1.0e-9)
        val scaled = Cad3dExport.scale(box, 2.0, 1.0, 0.5).getOrThrow()
        assertEquals(2.0, scaled.vertices[1].x, 1.0e-9)
        val rotated = Cad3dExport.rotate(box, 'z', 90.0).getOrThrow()
        assertEquals(1.0, rotated.vertices[0].x, 1.0e-9)
        assertTrue(Cad3dExport.scale(box, 0.0, 1.0, 1.0).isFailure)
        assertTrue(Cad3dExport.createCylinder("Bad", 1.0, 1.0, 4).isFailure)
    }

}
