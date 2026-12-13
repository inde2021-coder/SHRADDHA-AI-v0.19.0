package `in`.shraddha.ai.cad

/** Immutable hierarchy operations. Every mutation returns a validated scene or a failure. */
object CadSceneEditor {
    fun addObject(scene: CadScene, item: CadSceneObject, select: Boolean = true): Result<CadScene> = mutate(scene) {
        require(scene.objects.none { it.id == item.id }) { "CAD object ID already exists." }
        val next = scene.copy(objects = scene.objects + item, selectedObjectId = if (select) item.id else scene.selectedObjectId)
        CadSceneProjectCodec.validate(next).getOrThrow()
        next
    }

    fun rename(scene: CadScene, id: String, name: String): Result<CadScene> = mutate(scene) {
        val item = requireObject(scene, id)
        require(!item.locked) { "Unlock this CAD object before renaming it." }
        scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(name = name) else it })
            .also { CadSceneProjectCodec.validate(it).getOrThrow() }
    }

    fun reparent(scene: CadScene, id: String, parentId: String?): Result<CadScene> = mutate(scene) {
        val item = requireObject(scene, id)
        require(!item.locked) { "Unlock this CAD object before changing its parent." }
        require(parentId == null || scene.objects.any { it.id == parentId }) { "New parent does not exist." }
        require(parentId != id) { "An object cannot be its own parent." }
        scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(parentId = parentId) else it })
            .also { CadSceneProjectCodec.validate(it).getOrThrow() }
    }

    /** Deletes the selected object and all descendants to avoid orphaned children. */
    fun removeSubtree(scene: CadScene, id: String): Result<CadScene> = mutate(scene) {
        requireObject(scene, id)
        val removed = linkedSetOf(id)
        var changed: Boolean
        do {
            changed = false
            scene.objects.forEach { item ->
                if (item.parentId != null && item.parentId in removed && removed.add(item.id)) changed = true
            }
        } while (changed)
        require(removed.none { objectId -> scene.objects.first { it.id == objectId }.locked }) {
            "Unlock all objects in this hierarchy before deleting it."
        }
        val remaining = scene.objects.filterNot { it.id in removed }
        val selected = scene.selectedObjectId?.takeUnless { it in removed }
        scene.copy(objects = remaining, selectedObjectId = selected)
            .also { CadSceneProjectCodec.validate(it).getOrThrow() }
    }

    fun setTransform(scene: CadScene, id: String, transform: CadObjectTransform): Result<CadScene> = mutate(scene) {
        val item = requireObject(scene, id)
        require(!item.locked) { "Unlock this CAD object before changing its transform." }
        val next = scene.copy(objects = scene.objects.map {
            if (it.id == id) it.copy(transform = transform) else it
        })
        CadSceneProjectCodec.validate(next).getOrThrow()
        next
    }

    fun setVisible(scene: CadScene, id: String, visible: Boolean): Result<CadScene> = mutate(scene) {
        requireObject(scene, id)
        scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(visible = visible) else it })
    }

    fun setLocked(scene: CadScene, id: String, locked: Boolean): Result<CadScene> = mutate(scene) {
        requireObject(scene, id)
        scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(locked = locked) else it })
    }

    fun select(scene: CadScene, id: String?): Result<CadScene> = mutate(scene) {
        require(id == null || scene.objects.any { it.id == id }) { "Selected CAD object does not exist." }
        scene.copy(selectedObjectId = id)
    }

    fun replaceMesh(scene: CadScene, id: String, mesh: CadMesh): Result<CadScene> = mutate(scene) {
        val item = requireObject(scene, id)
        require(!item.locked) { "Unlock this CAD object before editing its mesh." }
        Cad3dExport.validate(mesh).getOrThrow()
        scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(mesh = mesh) else it })
            .also { CadSceneProjectCodec.validate(it).getOrThrow() }
    }

    private fun requireObject(scene: CadScene, id: String): CadSceneObject =
        scene.objects.firstOrNull { it.id == id } ?: error("CAD object was not found.")

    private inline fun mutate(scene: CadScene, operation: () -> CadScene): Result<CadScene> = runCatching {
        CadSceneProjectCodec.validate(scene).getOrThrow()
        operation().also { CadSceneProjectCodec.validate(it).getOrThrow() }
    }
}
