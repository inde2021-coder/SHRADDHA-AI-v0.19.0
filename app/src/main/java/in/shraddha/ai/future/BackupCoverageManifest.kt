package `in`.shraddha.ai.future

import org.json.JSONArray
import org.json.JSONObject

/**
 * Describes the portability boundary of a user backup.
 *
 * The manifest is informational but validated on restore: a malformed manifest must
 * never make an incomplete export look like a complete device image.
 */
internal object BackupCoverageManifest {
    private const val VERSION = 12
    private const val PREVIOUS_VERSION = 11
    private const val VERSION_TEN = 10
    private const val VERSION_NINE = 9
    private const val VERSION_EIGHT = 8
    private const val VERSION_SEVEN = 7
    private const val VERSION_SIX = 6
    private const val VERSION_FIVE = 5
    private const val VERSION_FOUR = 4
    private const val VERSION_THREE = 3
    private const val VERSION_TWO = 2
    private const val LEGACY_VERSION = 1

    private val included = listOf(
        "assistant_settings",
        "knowledge_graph",
        "task_planner_and_daily_research",
        "digital_twin_preferences",
        "conversation_memory_recap",
        "encrypted_voice_conversation_history",
        "audit_trail",
        "personal_knowledge_documents",
        "personal_knowledge_timeline_skills_and_routines",
        "akkps_plot_boundaries_and_gps_drafts",
        "main_brain_offline_task_queue",
        "device_people_care_and_task_records",
        "akkps_runner_module_inventory",
        "akkps_common_field_defaults",
        "expert_studio_results",
        "project_lab_plans_and_workflows",
        "multi_agent_evidence",
        "curriculum_progress",
        "learned_app_profiles",
        "personal_memory_records",
        "consent_gated_people_memory",
        "operator_workflow_checkpoints"
    )

    private val versionElevenIncluded = included.filterNot { it == "encrypted_voice_conversation_history" }
    private val versionSevenIncluded = versionElevenIncluded.filterNot { it == "akkps_common_field_defaults" }
    private val versionSixIncluded = versionSevenIncluded
    private val versionFiveIncluded = versionSixIncluded.filterNot { it == "akkps_runner_module_inventory" }
    private val versionFourIncluded = versionFiveIncluded.filterNot { it == "device_people_care_and_task_records" }
    private val versionThreeIncluded = versionFourIncluded.filterNot { it == "main_brain_offline_task_queue" }
    private val versionTwoIncluded = versionThreeIncluded.filterNot { it == "akkps_plot_boundaries_and_gps_drafts" }
    private val versionOneIncluded = versionTwoIncluded.filterNot { it == "personal_knowledge_timeline_skills_and_routines" }

    private val legacyExcluded = listOf(
        "api_keys_and_authentication_secrets",
        "biometric_templates_and_device_keystore_keys",
        "microphone_camera_and_accessibility_runtime_state",
        "downloaded_model_weights_and_voice_pack_files",
        "temporary_caches_and_runtime_databases",
        "android_permissions_and_external_app_data",
        "paired_device_private_keys_and_live_sessions"
    )

    private val versionEightExcluded = legacyExcluded + listOf(
        "assistant_avatar_and_external_media_files",
        "external_source_files_and_uri_grants"
    )

    private val versionNineExcluded = versionEightExcluded + "external_action_journals_and_pending_side_effects"
    private val versionTenExcluded = versionNineExcluded + "remote_firebase_vault_records_and_account_credentials"
    private val versionElevenExcluded = versionTenExcluded + "device_specific_privacy_and_notification_consents"
    private val excluded = versionElevenExcluded + "guardian_controls_and_learning_usage_state"

    fun create(): JSONObject = JSONObject()
        .put("version", VERSION)
        .put("kind", "user_data_backup_not_full_device_image")
        .put("included", JSONArray(included))
        .put("excluded", JSONArray(excluded))

    fun validate(value: JSONObject) {
        require(value.opt("version") is Number) {
            "Unsupported backup coverage manifest version."
        }
        val version = value.optInt("version", -1)
        require(version in setOf(VERSION, PREVIOUS_VERSION, VERSION_TEN, VERSION_NINE, VERSION_EIGHT, VERSION_SEVEN, VERSION_SIX, VERSION_FIVE, VERSION_FOUR, VERSION_THREE, VERSION_TWO, LEGACY_VERSION)) {
            "Unsupported backup coverage manifest version."
        }
        require(value.opt("kind") == "user_data_backup_not_full_device_image") {
            "Backup coverage manifest kind is invalid."
        }
        val expectedIncluded = when (version) {
            LEGACY_VERSION -> versionOneIncluded
            PREVIOUS_VERSION -> versionElevenIncluded
            VERSION_TEN -> versionElevenIncluded
            VERSION_NINE -> versionElevenIncluded
            VERSION_EIGHT -> versionElevenIncluded
            VERSION_SEVEN -> versionSevenIncluded
            VERSION_SIX -> versionSevenIncluded
            VERSION_FIVE -> versionFiveIncluded
            VERSION_FOUR -> versionFourIncluded
            VERSION_THREE -> versionThreeIncluded
            VERSION_TWO -> versionTwoIncluded
            else -> included
        }
        require(readNames(value, "included") == expectedIncluded) {
            "Backup coverage manifest does not match the supported included data sections."
        }
        val expectedExcluded = when {
            version >= 12 -> excluded
            version == 11 -> versionElevenExcluded
            version == 10 -> versionTenExcluded
            version == 9 -> versionNineExcluded
            version >= 7 -> versionEightExcluded
            else -> legacyExcluded
        }
        require(readNames(value, "excluded") == expectedExcluded) {
            "Backup coverage manifest does not match the documented excluded device data."
        }
    }

    /**
     * A manifest must describe sections that are actually present in the decrypted payload.
     * This prevents a truncated or hand-edited export from claiming complete portable coverage.
     */
    fun validatePayload(value: JSONObject, payload: JSONObject) {
        validate(value)
        val version = value.getInt("version")
        val requiredKeys = linkedMapOf(
            "assistant_settings" to listOf("settings", "assistantName"),
            "knowledge_graph" to listOf("knowledgeGraph"),
            "task_planner_and_daily_research" to listOf("tasks", "dailyBriefingEnabled", "dailyResearchEnabled", "dailyResearchTopics"),
            "digital_twin_preferences" to listOf("digitalTwin"),
            "conversation_memory_recap" to listOf("conversationMemoryEnabled", "conversationRecap"),
            "encrypted_voice_conversation_history" to listOf("voiceConversationMemory"),
            "audit_trail" to listOf("auditTrail"),
            "personal_knowledge_documents" to listOf("personalKnowledgeDocuments"),
            "personal_knowledge_timeline_skills_and_routines" to listOf("personalKnowledgeRecords"),
            "akkps_plot_boundaries_and_gps_drafts" to listOf("akkpsLocalRecords"),
            "main_brain_offline_task_queue" to listOf("mainBrainOfflineTasks"),
            "device_people_care_and_task_records" to listOf("deviceUserRecords"),
            "akkps_runner_module_inventory" to listOf("akkpsLocalRecords"),
            "akkps_common_field_defaults" to listOf("akkpsLocalRecords"),
            "expert_studio_results" to listOf("expertStudioResults"),
            "project_lab_plans_and_workflows" to listOf("projectLabPlans", "projectWorkflowCheckpoints"),
            "multi_agent_evidence" to listOf("multiAgentEvidence"),
            "curriculum_progress" to listOf("curriculumProgress"),
            "learned_app_profiles" to listOf("learnedAppProfiles"),
            "personal_memory_records" to listOf("personalMemoryRecords"),
            "consent_gated_people_memory" to listOf("peopleMemoryRecords"),
            "operator_workflow_checkpoints" to listOf("operatorWorkflowCheckpoints")
        )
        val names = readNames(value, "included")
        names.flatMap { requiredKeys[it].orEmpty() }.distinct().forEach { key ->
            require(payload.has(key) && !payload.isNull(key)) {
                "Backup manifest claims '$key' coverage, but the payload section is missing."
            }
        }
        if (version >= 8 && "akkps_common_field_defaults" in names) {
            val akkps = payload.optJSONObject("akkpsLocalRecords")
                ?: error("AKKPS portable backup section is malformed.")
            require(akkps.optInt("version", -1) >= 2 && akkps.optJSONObject("commonFields") != null) {
                "Backup manifest claims AKKPS common defaults, but that payload is missing."
            }
        }
    }

    private fun readNames(value: JSONObject, key: String): List<String> {
        val array = value.optJSONArray(key) ?: error("Backup coverage manifest '$key' list is missing.")
        require(array.length() in 1..32) { "Backup coverage manifest '$key' list is invalid." }
        return (0 until array.length()).map { index ->
            val item = array.opt(index)
            require(item is String && item.matches(Regex("[a-z0-9_]{2,80}"))) {
                "Backup coverage manifest contains an invalid section name."
            }
            item
        }.also { names ->
            require(names.distinct().size == names.size) {
                "Backup coverage manifest contains duplicate section names."
            }
        }
    }
}
