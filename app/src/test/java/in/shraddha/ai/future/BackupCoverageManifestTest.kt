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
            .filterNot { it in setOf("personal_knowledge_timeline_skills_and_routines", "akkps_plot_boundaries_and_gps_drafts", "main_brain_offline_task_queue", "device_people_care_and_task_records", "akkps_runner_module_inventory", "akkps_common_field_defaults", "encrypted_voice_conversation_history", "encrypted_voice_conversation_history", "encrypted_voice_conversation_history", "encrypted_voice_conversation_history", "encrypted_voice_conversation_history") }
        previous.put("version", 1)
            .put("included", JSONArray(currentNames))
            .put("excluded", legacyExcluded())

        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionTwoManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it in setOf("akkps_plot_boundaries_and_gps_drafts", "main_brain_offline_task_queue", "device_people_care_and_task_records", "akkps_runner_module_inventory", "akkps_common_field_defaults") }
        previous.put("version", 2).put("included", JSONArray(names)).put("excluded", legacyExcluded())
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionThreeManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it in setOf("main_brain_offline_task_queue", "device_people_care_and_task_records", "akkps_runner_module_inventory", "akkps_common_field_defaults") }
        previous.put("version", 3).put("included", JSONArray(names)).put("excluded", legacyExcluded())
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionFourManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it in setOf("device_people_care_and_task_records", "akkps_runner_module_inventory", "akkps_common_field_defaults") }
        previous.put("version", 4).put("included", JSONArray(names)).put("excluded", legacyExcluded())
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionFiveManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it in setOf("akkps_runner_module_inventory", "akkps_common_field_defaults") }
        previous.put("version", 5).put("included", JSONArray(names)).put("excluded", legacyExcluded())
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionSixManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it in setOf("akkps_common_field_defaults", "encrypted_voice_conversation_history") }
        previous.put("version", 6)
            .put("included", JSONArray(names))
            .put("excluded", legacyExcluded())
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionSevenManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val included = previous.getJSONArray("included")
        val names = (0 until included.length()).map { included.getString(it) }
            .filterNot { it == "akkps_common_field_defaults" }
        previous.put("version", 7)
            .put("included", JSONArray(names))
            .put("excluded", versionEightExcluded())
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionEightManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
            .put("version", 8)
            .put("excluded", versionEightExcluded())
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionNineManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
            .put("version", 9)
            .put("excluded", versionNineExcluded())
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionTenManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val names = (0 until previous.getJSONArray("included").length())
            .map { previous.getJSONArray("included").getString(it) }
            .filterNot { it == "encrypted_voice_conversation_history" }
        previous.put("version", 10)
            .put("included", JSONArray(names))
            .put("excluded", versionTenExcluded())
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionElevenManifestRemainsRestorable() {
        val previous = BackupCoverageManifest.create()
        val names = (0 until previous.getJSONArray("included").length())
            .map { previous.getJSONArray("included").getString(it) }
            .filterNot { it == "encrypted_voice_conversation_history" }
        previous.put("version", 11).put("included", JSONArray(names))
        BackupCoverageManifest.validate(previous)
    }

    @Test
    fun versionElevenManifestRemainsRestorable() {
        val current = BackupCoverageManifest.create()
        BackupCoverageManifest.validate(current)
        assertEquals(11, current.getInt("version"))
        assertTrue(current.getJSONArray("excluded").toString().contains("device_specific_privacy_and_notification_consents"))
    }

    private fun versionTenExcluded() = versionNineExcluded().put(
        "remote_firebase_vault_records_and_account_credentials"
    )

    private fun versionNineExcluded() = versionEightExcluded().put(
        "external_action_journals_and_pending_side_effects"
    )

    private fun versionEightExcluded() = JSONArray().apply {
        put("api_keys_and_authentication_secrets")
        put("biometric_templates_and_device_keystore_keys")
        put("microphone_camera_and_accessibility_runtime_state")
        put("downloaded_model_weights_and_voice_pack_files")
        put("temporary_caches_and_runtime_databases")
        put("android_permissions_and_external_app_data")
        put("paired_device_private_keys_and_live_sessions")
        put("assistant_avatar_and_external_media_files")
        put("external_source_files_and_uri_grants")
    }

    private fun legacyExcluded() = JSONArray().apply {
        put("api_keys_and_authentication_secrets")
        put("biometric_templates_and_device_keystore_keys")
        put("microphone_camera_and_accessibility_runtime_state")
        put("downloaded_model_weights_and_voice_pack_files")
        put("temporary_caches_and_runtime_databases")
        put("android_permissions_and_external_app_data")
        put("paired_device_private_keys_and_live_sessions")
    }

    @Test
    fun generatedManifestMustMatchActualPayloadSections() {
        val manifest = BackupCoverageManifest.create()
        val payload = completePayload()
        BackupCoverageManifest.validatePayload(manifest, payload)

        payload.remove("peopleMemoryRecords")
        assertTrue(runCatching {
            BackupCoverageManifest.validatePayload(manifest, payload)
        }.isFailure)
    }

    @Test
    fun currentManifestRequiresAkkpsCommonDefaultsPayload() {
        val manifest = BackupCoverageManifest.create()
        val payload = completePayload()
        val akkps = JSONObject().put("version", 1).put("records", JSONObject())
        payload.put("akkpsLocalRecords", akkps)

        assertTrue(runCatching {
            BackupCoverageManifest.validatePayload(manifest, payload)
        }.isFailure)
    }

    private fun completePayload() = JSONObject().apply {
        listOf(
            "settings", "assistantName", "knowledgeGraph", "tasks",
            "dailyBriefingEnabled", "dailyResearchEnabled", "dailyResearchTopics",
            "digitalTwin", "conversationMemoryEnabled", "conversationRecap", "auditTrail",
            "personalKnowledgeDocuments", "personalKnowledgeRecords", "akkpsLocalRecords",
            "mainBrainOfflineTasks", "deviceUserRecords", "expertStudioResults",
            "projectLabPlans", "projectWorkflowCheckpoints", "multiAgentEvidence",
            "curriculumProgress", "learnedAppProfiles", "personalMemoryRecords",
            "peopleMemoryRecords", "operatorWorkflowCheckpoints"
        ).forEach { key -> put(key, JSONObject()) }
        put("akkpsLocalRecords", JSONObject()
            .put("version", 2)
            .put("records", JSONObject())
            .put("commonFields", JSONObject()))
    }

    @Test
    fun unknownManifestVersionIsRejected() {
        val manifest = BackupCoverageManifest.create().put("version", 99)
        assertTrue(runCatching { BackupCoverageManifest.validate(manifest) }.isFailure)
    }
}
