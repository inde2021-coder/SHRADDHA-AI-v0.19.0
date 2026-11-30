package `in`.shraddha.ai.cad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CadSceneEditorTest {
    private fun base(): CadScene {
        val mesh = Cad3dExport.createBox("Mesh", 2.0, 2.0, 2.0).getOrThrow()
        return CadScene("Scene", listOf(
            CadSceneObject("root", "Root", mesh),
            CadSceneObject("child", "Child", mesh, parentId = "root"),
            CadSceneObject("grandchild", "Grandchild", mesh, parentId = "child")
        ), selectedObjectId = "grandchild")
    }

    @Test fun addsSelectsRenamesAndReparentsObjects() {
        val scene = base()
        val mesh = scene.objects.first().mesh
        val added = CadSceneEditor.addObject(scene, CadSceneObject("other", "Other", mesh)).getOrThrow()
        assertEquals("other", added.selectedObjectId)
        val renamed = CadSceneEditor.rename(added, "other", "Renamed").getOrThrow()
        assertEquals("Renamed", renamed.objects.first { it.id == "other" }.name)
        val reparented = CadSceneEditor.reparent(renamed, "other", "root").getOrThrow()
        assertEquals("root", reparented.objects.first { it.id == "other" }.parentId)
    }

    @Test fun rejectsCyclesAndMissingParents() {
        val scene = base()
        assertTrue(CadSceneEditor.reparent(scene, "root", "grandchild").isFailure)
        assertTrue(CadSceneEditor.reparent(scene, "child", "missing").isFailure)
    }

    @Test fun subtreeRemovalDeletesDescendantsAndClearsSelection() {
        val result = CadSceneEditor.removeSubtree(base(), "child").getOrThrow()
        assertEquals(listOf("root"), result.objects.map { it.id })
        assertEquals(null, result.selectedObjectId)
    }

    @Test fun visibilityAndLockStateArePersisted() {
        val scene = base()
        val hidden = CadSceneEditor.setVisible(scene, "child", false).getOrThrow()
        assertFalse(hidden.objects.first { it.id == "child" }.visible)
        val locked = CadSceneEditor.setLocked(hidden, "child", true).getOrThrow()
        assertTrue(locked.objects.first { it.id == "child" }.locked)
        assertTrue(CadSceneEditor.rename(locked, "child", "Nope").isFailure)
        assertTrue(CadSceneEditor.removeSubtree(locked, "root").isFailure)
    }

    @Test fun objectTransformsCanBeUpdatedButNotWhenLocked() {
        val scene = base()
        val transform = CadObjectTransform(positionX = 4.0, rotationY = 45.0, scaleX = 2.0)
        val updated = CadSceneEditor.setTransform(scene, "child", transform).getOrThrow()
        assertEquals(transform, updated.objects.first { it.id == "child" }.transform)
        val locked = CadSceneEditor.setLocked(updated, "child", true).getOrThrow()
        assertTrue(CadSceneEditor.setTransform(locked, "child", CadObjectTransform()).isFailure)
    }

    @Test fun lockedObjectCannotHaveItsMeshReplaced() {
        val scene = base()
        val locked = CadSceneEditor.setLocked(scene, "root", true).getOrThrow()
        assertTrue(CadSceneEditor.replaceMesh(locked, "root", scene.objects.first().mesh).isFailure)
    }
}
