package `in`.shraddha.ai.operator

import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Vercel API access with caller-supplied credentials and explicit deployment approval. */
class VercelProjectOperator(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(45, TimeUnit.SECONDS).connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
) {
    data class ApiResult(val statusCode: Int, val body: JSONObject) {
        val successful: Boolean get() = statusCode in 200..299
    }

    fun listProjects(token: String, search: String? = null, limit: Int = 50): Result<ApiResult> {
        require(limit in 1..100)
        val url = HttpUrl.Builder().scheme("https").host("api.vercel.com").addPathSegments("v9/projects")
            .addQueryParameter("limit", limit.toString())
            .apply { search?.trim()?.takeIf { it.isNotEmpty() }?.let { addQueryParameter("search", it.take(100)) } }.build()
        return request(token, url, "GET")
    }

    fun listDeployments(token: String, projectId: String, limit: Int = 20, target: String? = null): Result<ApiResult> {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{2,128}"))) { "Invalid Vercel project identifier." }
        require(limit in 1..100)
        require(target == null || target in setOf("production", "preview"))
        val url = HttpUrl.Builder().scheme("https").host("api.vercel.com").addPathSegments("v6/deployments")
            .addQueryParameter("projectId", projectId).addQueryParameter("limit", limit.toString())
            .apply { target?.let { addQueryParameter("target", it) } }.build()
        return request(token, url, "GET")
    }

    fun inspectDeployment(token: String, deploymentId: String): Result<ApiResult> {
        require(deploymentId.matches(Regex("[A-Za-z0-9_-]{2,160}"))) { "Invalid deployment identifier." }
        val url = HttpUrl.Builder().scheme("https").host("api.vercel.com")
            .addPathSegments("v13/deployments").addPathSegment(deploymentId).build()
        return request(token, url, "GET")
    }

    /** Production is blocked unless both general and production-specific approvals are true. */
    fun createGitDeployment(
        token: String, projectId: String, projectName: String, repositoryId: String, branch: String, commitSha: String?,
        target: String, approved: Boolean, productionApproved: Boolean = false
    ): Result<ApiResult> {
        require(approved) { "Deployment requires explicit user approval." }
        require(projectId.matches(Regex("[A-Za-z0-9_-]{2,128}"))) { "Invalid Vercel project ID." }
        require(projectName.matches(Regex("[a-z0-9][a-z0-9_-]{0,99}"))) { "Invalid project name." }
        val numericRepositoryId = repositoryId.toLongOrNull()
            ?: throw IllegalArgumentException("GitHub repository ID must be numeric.")
        require(numericRepositoryId > 0L) { "Invalid GitHub repository ID." }
        require(branch.isNotBlank() && branch.length <= 200 && !branch.contains("..")) { "Invalid Git branch." }
        require(target in setOf("preview", "production"))
        if (target == "production") require(productionApproved) { "Production deployment requires separate approval." }
        if (commitSha != null) require(commitSha.matches(Regex("[a-fA-F0-9]{40}"))) { "Invalid commit SHA." }
        val gitSource = JSONObject().put("type", "github").put("repoId", numericRepositoryId).put("ref", branch)
        if (commitSha != null) gitSource.put("sha", commitSha)
        val payload = JSONObject().put("name", projectName).put("project", projectId)
            .put("target", target).put("gitSource", gitSource)
        val url = HttpUrl.Builder().scheme("https").host("api.vercel.com").addPathSegments("v13/deployments").build()
        return request(token, url, "POST", payload)
    }

    private fun request(token: String, url: HttpUrl, method: String, payload: JSONObject? = null): Result<ApiResult> = runCatching {
        val cleanToken = token.trim()
        require(cleanToken.length in 20..4096 && !cleanToken.any { it.isWhitespace() }) { "Enter a valid Vercel access token." }
        val builder = Request.Builder().url(url).header("Authorization", "Bearer $cleanToken").header("Accept", "application/json")
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post((payload ?: JSONObject()).toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            else -> throw IllegalArgumentException("Unsupported Vercel API method.")
        }
        client.newCall(builder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrElse {
                JSONObject().put("message", if (response.isSuccessful) "Unreadable Vercel response." else "Vercel API request failed.")
            }
            ApiResult(response.code, json)
        }
    }
}
