package `in`.shraddha.ai.brain

import org.junit.Assert.*
import org.junit.Test

class LocalBrainCoordinatorTest {
    private fun availability(
        localModel: Boolean = false,
        localKnowledge: Boolean = false,
        network: Boolean = true,
        cloudOptIn: Boolean = false,
        quota: Boolean = true
    ) = OfflineFirstRoutingPolicy.Availability(
        deterministicSkillAvailable = false,
        localModelAvailable = localModel,
        localKnowledgeAvailable = localKnowledge,
        networkAvailable = network,
        freeApiEnabledByUser = cloudOptIn,
        freeQuotaAvailable = quota
    )

    @Test fun localModelFailureNeverTriggersCloudFallback() {
        var cloudCalls = 0
        val outcome = LocalBrainCoordinator.answer(
            OfflineFirstRoutingPolicy.TaskKind.GENERAL_CHAT,
            availability(localModel = true, cloudOptIn = true),
            LocalBrainCoordinator.Engines(
                localModel = { error("model crashed") },
                freeApi = { cloudCalls++; "cloud response" }
            )
        )
        assertFalse(outcome.successful)
        assertFalse(outcome.usedCloud)
        assertEquals(0, cloudCalls)
    }

    @Test fun cloudIsBlockedWithoutExplicitOptIn() {
        var cloudCalls = 0
        val outcome = LocalBrainCoordinator.answer(
            OfflineFirstRoutingPolicy.TaskKind.GENERAL_CHAT,
            availability(network = true, cloudOptIn = false),
            LocalBrainCoordinator.Engines(freeApi = { cloudCalls++; "should not run" })
        )
        assertEquals(OfflineFirstRoutingPolicy.Route.EXPLAIN_OFFLINE_LIMIT, outcome.route)
        assertEquals(0, cloudCalls)
        assertFalse(outcome.usedCloud)
    }

    @Test fun freeApiRunsOnlyAfterPolicyAuthorizesIt() {
        var cloudCalls = 0
        val outcome = LocalBrainCoordinator.answer(
            OfflineFirstRoutingPolicy.TaskKind.LIVE_INFORMATION,
            availability(cloudOptIn = true),
            LocalBrainCoordinator.Engines(freeApi = { cloudCalls++; "online answer" })
        )
        assertTrue(outcome.successful)
        assertTrue(outcome.usedCloud)
        assertEquals(1, cloudCalls)
    }

    @Test fun localKnowledgeWinsForPrivateDocumentQuestions() {
        var modelCalls = 0
        val outcome = LocalBrainCoordinator.answer(
            OfflineFirstRoutingPolicy.TaskKind.DOCUMENT_QA,
            availability(localModel = true, localKnowledge = true),
            LocalBrainCoordinator.Engines(
                localModel = { modelCalls++; "model" },
                localKnowledge = { "source-grounded answer" }
            )
        )
        assertEquals(OfflineFirstRoutingPolicy.Route.LOCAL_KNOWLEDGE, outcome.route)
        assertEquals("source-grounded answer", outcome.text)
        assertEquals(0, modelCalls)
        assertFalse(outcome.usedCloud)
    }
}
