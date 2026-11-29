package `in`.shraddha.ai.operator.learning

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject
import java.security.MessageDigest

/** Per-package learning profiles encrypted at rest with the Android Keystore-backed feature store. */
class AppProfileStore(context: Context) {
    private val appContext = context.applicationContext
    private val encrypted = EncryptedFeatureStore(appContext)
    private val legacyPrefs = appContext.getSharedPreferences("app_learning_profiles_v1", Context.MODE_PRIVATE)

    @Synchronized
    private fun migrateLegacyProfiles() {
        val marker = encrypted.get(MIGRATION_MARKER).getOrThrow()
        if (marker == "complete") {
            if (legacyPrefs.all.isNotEmpty()) {
                check(legacyPrefs.edit().clear().commit()) { "Could not remove migrated plaintext app profiles" }
            }
            return
        }
        val migrated = linkedMapOf<String, String>()
        legacyPrefs.all.values.forEach { rawValue ->
            val raw = rawValue as? String ?: error("Legacy app profile contains an unsupported value")
            val profile = AppTrainingProfile.fromJson(JSONObject(raw))
            require(profile.packageName.isNotBlank()) { "Legacy app profile has no package name" }
            migrated[key(profile.packageName)] = profile.toJson().toString()
        }
        migrated[MIGRATION_MARKER] = "complete"
        encrypted.putAll(migrated).getOrThrow()
        check(legacyPrefs.edit().clear().commit()) { "Encrypted profiles saved, but legacy plaintext cleanup failed" }
    }

    @Synchronized
    fun get(packageName: String): AppTrainingProfile? {
        require(packageName.isNotBlank())
        migrateLegacyProfiles()
        val raw = encrypted.get(key(packageName)).getOrThrow()
        return raw.takeIf { it.isNotBlank() }?.let { AppTrainingProfile.fromJson(JSONObject(it)) }
    }

    @Synchronized
    fun save(profile: AppTrainingProfile): Boolean = runCatching {
        require(profile.packageName.isNotBlank())
        migrateLegacyProfiles()
        encrypted.put(key(profile.packageName), profile.toJson().toString()).getOrThrow()
    }.isSuccess

    @Synchronized
    fun upsertAnchor(packageName: String, displayName: String, anchor: SemanticAnchor): AppTrainingProfile {
        val old = get(packageName) ?: AppTrainingProfile(packageName, displayName)
        val merged = old.anchors.filterNot { it.role.equals(anchor.role, true) && it.label.equals(anchor.label, true) } + anchor
        return old.copy(displayName = displayName, updatedAt = System.currentTimeMillis(), anchors = merged).also {
            check(save(it)) { "Encrypted app profile save failed" }
        }
    }

    @Synchronized
    fun saveWorkflow(packageName: String, displayName: String, name: String, steps: List<LearnedStep>): AppTrainingProfile {
        require(name.isNotBlank() && steps.isNotEmpty() && steps.size <= 100)
        val old = get(packageName) ?: AppTrainingProfile(packageName, displayName)
        return old.copy(updatedAt = System.currentTimeMillis(), workflows = old.workflows + (name to steps.take(100))).also {
            check(save(it)) { "Encrypted workflow save failed" }
        }
    }

    /** Portable encrypted-backup snapshot of learned app profiles; restoring never executes workflows. */
    @Synchronized
    fun exportForBackup(): Result<List<AppTrainingProfile>> = runCatching {
        all().also { validateBackupProfiles(it).getOrThrow() }
    }

    @Synchronized
    fun validateBackupProfiles(profiles: List<AppTrainingProfile>): Result<Unit> = runCatching {
        require(profiles.size <= 100) { "Backup contains too many learned app profiles." }
        require(profiles.map { it.packageName }.distinct().size == profiles.size) {
            "Backup contains duplicate app profile package names."
        }
        profiles.forEach { profile ->
            require(profile.packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) && profile.packageName.length <= 255)
            require(profile.displayName.isNotBlank() && profile.displayName.length <= 160)
            require(profile.version in 1..100 && profile.updatedAt > 0L && profile.notes.length <= 4_000)
            require(profile.anchors.size <= 300 && profile.workflows.size <= 50)
            profile.anchors.forEach { anchor ->
                require(anchor.role.length <= 80 && anchor.label.length <= 200 &&
                    anchor.resourceId.length <= 300 && anchor.contentDescription.length <= 300 &&
                    anchor.className.length <= 200 && anchor.parentLabel.length <= 200 &&
                    anchor.packageName.length <= 255 && anchor.confidence.isFinite() &&
                    anchor.confidence in 0.0f..1.0f)
            }
            profile.workflows.forEach { (name, steps) ->
                require(name.isNotBlank() && name.length <= 120 && steps.size in 1..100)
                steps.forEach { step ->
                    require(step.id.isNotBlank() && step.id.length <= 80 &&
                        step.action.isNotBlank() && step.action.length <= 80 &&
                        step.targetRole.length <= 80 && step.targetLabel.length <= 200 &&
                        step.inputTemplate.length <= 2_000 && step.expectedText.length <= 500)
                }
            }
            require(profile.toJson().toString().length <= 250_000) { "A learned app profile is too large." }
        }
    }

    @Synchronized
    fun restoreFromBackup(profiles: List<AppTrainingProfile>): Result<Unit> = runCatching {
        validateBackupProfiles(profiles).getOrThrow()
        migrateLegacyProfiles()
        val values = linkedMapOf<String, String>()
        profiles.forEach { profile -> values[key(profile.packageName)] = profile.toJson().toString() }
        val oldKeys = encrypted.getAllWithPrefixes(setOf(PROFILE_PREFIX)).getOrThrow().keys
        encrypted.putAllAndRemove(values, oldKeys - values.keys).getOrThrow()
    }

    @Synchronized
    fun all(): List<AppTrainingProfile> {
        migrateLegacyProfiles()
        return encrypted.getAllWithPrefixes(setOf(PROFILE_PREFIX)).getOrThrow().values
            .map { AppTrainingProfile.fromJson(JSONObject(it)) }
            .sortedBy { it.displayName.lowercase() }
    }

    @Synchronized
    fun delete(packageName: String) {
        migrateLegacyProfiles()
        check(encrypted.remove(key(packageName))) { "Encrypted app profile delete failed" }
    }

    private fun key(packageName: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(packageName.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        return PROFILE_PREFIX + digest
    }

    companion object {
        private const val PROFILE_PREFIX = "app_profile_"
        private const val MIGRATION_MARKER = "app_profiles_migrated_v1"
    }
}
