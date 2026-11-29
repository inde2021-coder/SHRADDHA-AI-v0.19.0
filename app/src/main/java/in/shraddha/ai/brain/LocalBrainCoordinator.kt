package `in`.shraddha.ai.brain

/**
 * Executes offline-first routing without silently changing trust boundaries.
 * A local engine failure is returned; it is never permission to upload the prompt.
 * Cloud execution is reachable only when policy selected FREE_API after explicit opt-in.
 */
object LocalBrainCoordinator {
    data class Engines(
        val deterministic: (() -> String)? = null,
        val localModel: (() -> String)? = null,
        val localKnowledge: (() -> String)? = null,
        val freeApi: (() -> String)? = null
    )

    data class Outcome(
        val route: OfflineFirstRoutingPolicy.Route,
        val text: String,
        val usedCloud: Boolean,
        val failure: String? = null
    ) {
        val successful: Boolean get() = failure == null && text.isNotBlank()
    }

    fun answer(
        task: OfflineFirstRoutingPolicy.TaskKind,
        availability: OfflineFirstRoutingPolicy.Availability,
        engines: Engines
    ): Outcome {
        val decision = OfflineFirstRoutingPolicy.choose(task, availability)
        val engine = when (decision.route) {
            OfflineFirstRoutingPolicy.Route.LOCAL_DETERMINISTIC_SKILL -> engines.deterministic
            OfflineFirstRoutingPolicy.Route.LOCAL_MODEL -> engines.localModel
            OfflineFirstRoutingPolicy.Route.LOCAL_KNOWLEDGE -> engines.localKnowledge
            OfflineFirstRoutingPolicy.Route.FREE_API -> {
                check(decision.maySendUserContentToCloud) { "Cloud route selected without explicit authorization." }
                engines.freeApi
            }
            OfflineFirstRoutingPolicy.Route.EXPLAIN_OFFLINE_LIMIT -> null
        }
        if (engine == null) {
            val blocked = decision.route == OfflineFirstRoutingPolicy.Route.EXPLAIN_OFFLINE_LIMIT
            return Outcome(decision.route, if (blocked) decision.reason else "Selected engine unavailable; no fallback attempted.", false,
                if (blocked) null else "Selected engine is unavailable.")
        }
        return try {
            val response = engine().trim()
            if (response.isBlank()) Outcome(decision.route, "Selected engine returned an empty response; no fallback attempted.",
                decision.route == OfflineFirstRoutingPolicy.Route.FREE_API, "Empty response")
            else Outcome(decision.route, response, decision.route == OfflineFirstRoutingPolicy.Route.FREE_API)
        } catch (error: Throwable) {
            if (error is ThreadDeath || error is VirtualMachineError) throw error
            Outcome(decision.route, "Selected engine failed; no automatic fallback attempted.",
                decision.route == OfflineFirstRoutingPolicy.Route.FREE_API, error.message ?: error.javaClass.simpleName)
        }
    }
}
