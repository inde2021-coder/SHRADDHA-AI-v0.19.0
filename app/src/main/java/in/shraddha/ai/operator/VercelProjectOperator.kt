package `in`.shraddha.ai.operator

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL

/**
 * Small synchronous Vercel REST client.
 *
 * Callers must execute methods off the main thread. Tokens are supplied per call
 * and are never persisted by this class.
 */
class VercelProjectOperator {
    data class ApiResult(
        val successful: Boolean,
        val statusCode: Int,
        val body: JSONObject
    )

    fun listProjects(token: String): Result<ApiResult> =
        request(token, "GET", "/v9/projects")

    fun listDeployments(token: String, projectId: String): Result<ApiResult> =
        request(token, "GET", "/v6/deployments?projectId=" + encode(projectId) + "&limit=20")

    fun inspectDeployment(token: String, deploymentId: String): Result<ApiResult> =
        request(token, "GET", "/v13/deployments/" + encode(deploymentId))

    fun createGitDeployment(
        token: String,
        projectId: String,
        projectName: String,
        repositoryId: String,
        branch: String,
        gitSha: String?,
        target: String,
        approved: Boolean,
        productionApproved: Boolean = false
    ): Result<ApiResult> {
        require(approved) { "Deployment के लिए स्पष्ट user approval आवश्यक है।" }
        require(target == "preview" || target == "production") { "Deployment target अमान्य है।" }
        if (target == "production") {
            require(productionApproved) { "Production deployment के लिए अंतिम अनुमति आवश्यक है।" }
        }
        require(projectId.isNotBlank() && projectName.isNotBlank() && repositoryId.toLongOrNull() != null && branch.isNotBlank()) {
            "Vercel project, numeric repository ID और Git branch आवश्यक हैं।"
        }

        val gitSource = JSONObject()
            .put("type", "github")
            .put("repoId", repositoryId.toLong())
            .put("ref", branch)
        if (!gitSha.isNullOrBlank()) gitSource.put("sha", gitSha)

        val payload = JSONObject()
            .put("name", projectName)
            .put("project", projectId)
            .put("gitSource", gitSource)
            .put("target", target)

        return request(token, "POST", "/v13/deployments", payload)
    }

    private fun request(
        token: String,
        method: String,
        path: String,
        payload: JSONObject? = null
    ): Result<ApiResult> = runCatching {
        require(token.isNotBlank()) { "Vercel token आवश्यक है।" }
        val connection = (URL("https://api.vercel.com$path").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            if (payload != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val body = runCatching { JSONObject(responseText) }.getOrElse {
                JSONObject().put("message", responseText.take(8_000))
            }
            ApiResult(status in 200..299, status, body)
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
