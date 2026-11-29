package `in`.shraddha.ai.future

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCoverageManifestTest {
    @Test
    fun generatedManifestDeclaresPortableAndExcludedData() {
        val manifest = BackupCoverageManifest.create()
        BackupCoverageManifest.validate(manifest)

        assertEquals("user_data_backup_not_full_device_image", manifest.getString("kind"))
        assertTrue(manifest.getJSONArray("included").length() >= 10)
        assertTrue(manifest.getJSONArray("excluded").length() >= 5)
    }

    @Test
    fun missingOrAlteredCoverageSectionsAreRejected() {
        val missing = BackupCoverageManifest.create().put("included", JSONArray())
        val altered = BackupCoverageManifest.create()
            .put("excluded", JSONArray().put("api_keys_and_authentication_secrets"))

        assertTrue(runCatching { BackupCoverageManifest.validate(missing) }.isFailure)
        assertTrue(runCatching { BackupCoverageManifest.validate(altered) }.isFailure)
    }

    @Test
    fun malformedAndDuplicateSectionNamesAreRejected() {
        val malformed = BackupCoverageManifest.create()
            .put("included", JSONArray().put("../secrets"))
        val duplicate = BackupCoverageManifest.create()
            .put("included", JSONArray().put("assistant_settings").put("assistant_settings"))

        assertTrue(runCatching { BackupCoverageManifest.validate(malformed) }.isFailure)
        assertTrue(runCatching { BackupCoverageManifest.validate(duplicate) }.isFailure)
    }

    @Test
    fun previousManifestVersionRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val currentNames = (0 until included.length()).map { included.getString(it) }
            .filterNot { it in setOf("personal_knowledge_timeline_skills_and_routines", "akkps_plot_boundaries_and_gps_drafts", "main_brain_offline_task_queue", "device_people_care_and_task_records", "akkps_runner_module_inventory") }
        previous.put("version", 1)
            .put("included", JSONArray(currentNames))

        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionTwoManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it in setOf("akkps_plot_boundaries_and_gps_drafts", "main_brain_offline_task_queue", "device_people_care_and_task_records", "akkps_runner_module_inventory") }
        previous.put("version", 2).put("included", JSONArray(names))
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionThreeManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it in setOf("main_brain_offline_task_queue", "device_people_care_and_task_records", "akkps_runner_module_inventory") }
        previous.put("version", 3).put("included", JSONArray(names))
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionFourManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it in setOf("device_people_care_and_task_records", "akkps_runner_module_inventory") }
        previous.put("version", 4).put("included", JSONArray(names))
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionFiveManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it == "akkps_runner_module_inventory" }
        previous.put("version", 5).put("included", JSONArray(names))
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun unknownManifestVersionIsRejected() {
        val manifest = BackupCoverageManifest.create().put("version", 99)
        assertTrue(runCatching { BackupCoverageManifest.validate(manifest) }.isFailure)
    }
}
