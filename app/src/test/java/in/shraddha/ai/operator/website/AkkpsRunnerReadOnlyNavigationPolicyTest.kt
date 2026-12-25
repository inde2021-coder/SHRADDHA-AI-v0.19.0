package `in`.shraddha.ai.operator.website

import org.junit.Assert.*
import org.junit.Test

class AkkpsRunnerReadOnlyNavigationPolicyTest {
    private val current = "https://www.akkps.ngo/runner"

    @Test fun allowsOnlyRunnerListsAndSingleRecordDetails() {
        assertEquals("https://www.akkps.ngo/runner/farmers",
            AkkpsRunnerReadOnlyNavigationPolicy.resolve("/runner/farmers", current))
        assertEquals("https://www.akkps.ngo/runner/plots/123",
            AkkpsRunnerReadOnlyNavigationPolicy.resolve("/runner/plots/123", current))
        assertEquals("https://www.akkps.ngo/runner/awd-reports/abc",
            AkkpsRunnerReadOnlyNavigationPolicy.resolve("/runner/awd-reports/abc", current))
    }

    @Test fun rejectsMutatingAndUncataloguedRoutes() {
        listOf("/runner/farmers/new", "/runner/farmers/123/edit", "/runner/plots/create-boundary",
            "/runner/sync", "/runner/profile", "/admin/farmers", "/runner/farmers/1/delete", "/runner/farmers/..", "/runner/plots/id%2Fedit", "/runner/plots/record.id")
            .forEach { assertNull(it, AkkpsRunnerReadOnlyNavigationPolicy.resolve(it, current)) }
    }

    @Test fun rejectsCrossOriginQueryAndFragmentNavigation() {
        listOf("https://evil.example/runner/farmers", "//evil.example/runner/farmers",
            "/runner/farmers?next=1", "/runner/farmers#edit")
            .forEach { assertNull(it, AkkpsRunnerReadOnlyNavigationPolicy.resolve(it, current)) }
    }

    @Test fun rejectsInvalidCurrentSessionAndTraversal() {
        assertNull(AkkpsRunnerReadOnlyNavigationPolicy.resolve("/runner/farmers", "https://evil.example/runner"))
        assertNull(AkkpsRunnerReadOnlyNavigationPolicy.resolve("/runner/../admin", current))
        assertNull(AkkpsRunnerReadOnlyNavigationPolicy.resolve("/runner/%2e%2e/admin", current))
    }
}
