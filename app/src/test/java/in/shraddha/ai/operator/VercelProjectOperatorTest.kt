package `in`.shraddha.ai.operator

import org.junit.Assert.assertTrue
import org.junit.Test

class VercelProjectOperatorTest {
    private val api = VercelProjectOperator()

    @Test
    fun productionDeploymentRequiresSeparateFinalApproval() {
        val error = runCatching {
            api.createGitDeployment(
                token = "not-used",
                projectId = "project-id",
                projectName = "shraddha",
                repositoryId = "12345",
                branch = "main",
                commitSha = null,
                target = "production",
                approved = true,
                productionApproved = false
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message?.contains("Production deployment requires separate approval.") == true)
    }

    @Test
    fun deploymentRejectsNonNumericRepositoryIdBeforeNetworkCall() {
        val error = runCatching {
            api.createGitDeployment(
                token = "not-used",
                projectId = "project-id",
                projectName = "shraddha",
                repositoryId = "owner/repository",
                branch = "main",
                commitSha = null,
                target = "preview",
                approved = true
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message?.contains("must be numeric.") == true)
    }

    @Test
    fun deploymentRejectsMissingUserApprovalBeforeNetworkCall() {
        val error = runCatching {
            api.createGitDeployment(
                token = "not-used",
                projectId = "project-id",
                projectName = "shraddha",
                repositoryId = "12345",
                branch = "main",
                commitSha = null,
                target = "preview",
                approved = false
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message?.contains("explicit user approval.") == true)
    }
}
