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
        assertEquals(12, manifest.getInt("version"))
        assertEquals("user_data_backup_not_full_device_image", manifest.getString("kind"))
        assertTrue(manifest.getJSONArray("included").length() >= 10)
        assertTrue(manifest.getJSONArray("excluded").length() >= 5)
    }

    @Test
    fun allHistoricalManifestVersionsRemainRestorable() {
        (1..12).forEach { version ->
            BackupCoverageManifest.validate(manifestFixture(version))
        }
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
    fun versionElevenPayloadRemainsValidWithoutVoiceHistorySection() {
        val payload = completePayload()
        payload.remove("voiceConversationMemory")
        assertTrue(runCatching {
            BackupCoverageManifest.validatePayload(manifestFixture(11), payload)
        }.isSuccess)
    }

    @Test
    fun versionTwelveRequiresVoiceHistorySection() {
        val payload = completePayload()
        payload.remove("voiceConversationMemory")
        assertTrue(runCatching {
            BackupCoverageManifest.validatePayload(BackupCoverageManifest.create(), payload)
        }.isFailure)
    }

    @Test
    fun currentManifestRequiresAkkpsCommonDefaultsPayload() {
        val payload = completePayload().put(
            "akkpsLocalRecords",
            JSONObject().put("version", 1).put("records", JSONObject())
        )
        assertTrue(runCatching {
            BackupCoverageManifest.validatePayload(BackupCoverageManifest.create(), payload)
        }.isFailure)
    }

    @Test
    fun unknownManifestVersionIsRejected() {
        val manifest = BackupCoverageManifest.create().put("version", 99)
        assertTrue(runCatching { BackupCoverageManifest.validate(manifest) }.isFailure)
    }

    private fun manifestFixture(version: Int): JSONObject {
        val manifest = BackupCoverageManifest.create()
        val notYetIncluded = when (version) {
            1 -> setOf(
                "personal_knowledge_timeline_skills_and_routines",
                "akkps_plot_boundaries_and_gps_drafts",
                "main_brain_offline_task_queue",
                "device_people_care_and_task_records",
                "akkps_runner_module_inventory",
                "akkps_common_field_defaults",
                "encrypted_voice_conversation_history"
            )
            2 -> setOf(
                "akkps_plot_boundaries_and_gps_drafts",
                "main_brain_offline_task_queue",
                "device_people_care_and_task_records",
                "akkps_runner_module_inventory",
                "akkps_common_field_defaults",
                "encrypted_voice_conversation_history"
            )
            3 -> setOf(
                "main_brain_offline_task_queue",
                "device_people_care_and_task_records",
                "akkps_runner_module_inventory",
                "akkps_common_field_defaults",
                "encrypted_voice_conversation_history"
            )
            4 -> setOf(
                "device_people_care_and_task_records",
                "akkps_runner_module_inventory",
                "akkps_common_field_defaults",
                "encrypted_voice_conversation_history"
            )
            5 -> setOf(
                "akkps_runner_module_inventory",
                "akkps_common_field_defaults",
                "encrypted_voice_conversation_history"
            )
            6, 7 -> setOf("akkps_common_field_defaults", "encrypted_voice_conversation_history")
            in 8..11 -> setOf("encrypted_voice_conversation_history")
            else -> emptySet()
        }
        val names = (0 until manifest.getJSONArray("included").length())
            .map { manifest.getJSONArray("included").getString(it) }
            .filterNot { it in notYetIncluded }
        val exclusions = when (version) {
            in 1..6 -> legacyExcluded()
            in 7..8 -> versionEightExcluded()
            9 -> versionNineExcluded()
            10 -> versionTenExcluded()
            11 -> versionElevenExcluded()
            else -> currentExcluded()
        }
        return manifest.put("version", version)
            .put("included", JSONArray(names))
            .put("excluded", exclusions)
    }

    private fun completePayload() = JSONObject().apply {
        listOf(
            "settings", "assistantName", "knowledgeGraph", "tasks",
            "dailyBriefingEnabled", "dailyResearchEnabled", "dailyResearchTopics",
            "digitalTwin", "conversationMemoryEnabled", "conversationRecap",
            "voiceConversationMemory", "auditTrail", "personalKnowledgeDocuments",
            "personalKnowledgeRecords", "akkpsLocalRecords", "mainBrainOfflineTasks",
            "deviceUserRecords", "expertStudioResults", "projectLabPlans",
            "projectWorkflowCheckpoints", "multiAgentEvidence", "curriculumProgress",
            "learnedAppProfiles", "personalMemoryRecords", "peopleMemoryRecords",
            "operatorWorkflowCheckpoints"
        ).forEach { key -> put(key, JSONObject()) }
        put("akkpsLocalRecords", JSONObject()
            .put("version", 2)
            .put("records", JSONObject())
            .put("commonFields", JSONObject()))
    }

    private fun versionElevenExcluded() = versionTenExcluded().put(
        "device_specific_privacy_and_notification_consents"
    )

    private fun currentExcluded() = versionElevenExcluded().put(
        "guardian_controls_and_learning_usage_state"
    )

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
}
