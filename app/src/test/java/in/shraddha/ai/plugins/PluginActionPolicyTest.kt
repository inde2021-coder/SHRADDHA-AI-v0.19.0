package `in`.shraddha.ai.plugins

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginActionPolicyTest {
    private fun response(type: String = "create_note") = JSONObject()
        .put("ok", true).put("verified", true).put("execution", "client-local-allowlisted")
        .put("codeExecution", false).put("requiresLocalExecution", true)
         .put("pluginId", "sample.notes").put("pluginName", "Sample Notes").put("version", "1.0.0")
        .put("actionIndex", 0).put("capabilities", JSONArray().put(type))
        .put("action", JSONObject().put("type", type).put("title", "Hello").put("body", "Safe body"))

    private fun signedManifest() = JSONObject()
        .put("id", "sample.notes")
        .put("name", "Sample Notes")
        .put("version", "1.0.0")
        .put("keyId", "shraddha.core")
        .put("capabilities", JSONArray().put("create_note"))
        .put("actions", JSONArray().put(
            JSONObject().put("type", "create_note").put("title", "Hello").put("body", "Safe body")
        ))

    private fun verificationResponse(manifest: JSONObject): JSONObject {
        val plugin = JSONObject()
            .put("id", manifest.optString("id"))
            .put("name", manifest.optString("name"))
            .put("version", manifest.optString("version"))
            .put("keyId", manifest.optString("keyId"))
            .put("verified", true)
            .put("execution", "declarative-allowlisted-only")
            .put("capabilities", JSONArray(manifest.optJSONArray("capabilities")?.toString() ?: "[]"))
            .put("actions", JSONArray(manifest.optJSONArray("actions")?.toString() ?: "[]"))
        return JSONObject().put("ok", true).put("plugin", plugin)
    }

    @Test fun verifyResponseMustExactlyMatchTheSignedManifest() {
        val manifest = signedManifest()
        assertEquals(
            "sample.notes",
            PluginActionPolicy.verifyManifest(verificationResponse(manifest), manifest).optString("id")
        )
        val changedAction = verificationResponse(manifest)
        changedAction.getJSONObject("plugin").getJSONArray("actions")
            .getJSONObject(0).put("body", "Different action")
        assertThrows(IllegalArgumentException::class.java) {
            PluginActionPolicy.verifyManifest(changedAction, manifest)
        }
        val changedIdentity = verificationResponse(manifest)
        changedIdentity.getJSONObject("plugin").put("id", "other.plugin")
        assertThrows(IllegalArgumentException::class.java) {
            PluginActionPolicy.verifyManifest(changedIdentity, manifest)
        }
        val changedCapabilities = verificationResponse(manifest)
        changedCapabilities.getJSONObject("plugin").put("capabilities", JSONArray().put("copy_text"))
        assertThrows(IllegalArgumentException::class.java) {
            PluginActionPolicy.verifyManifest(changedCapabilities, manifest)
        }
    }

    @Test fun rejectsHiddenControlsInSignedPluginIdentityAndManifestActions() {
        val badName = signedManifest().put("name", "Sample\u202ENotes")
        assertThrows(IllegalArgumentException::class.java) {
            PluginActionPolicy.verifyManifest(verificationResponse(badName), badName)
        }
        val badAction = signedManifest()
        badAction.getJSONArray("actions").getJSONObject(0).put("body", "safe\u0000body")
        assertThrows(IllegalArgumentException::class.java) {
            PluginActionPolicy.verifyManifest(verificationResponse(badAction), badAction)
        }
    }

    @Test fun acceptsOnlyVerifiedAllowlistedActionsWithDeclaredCapability() {
        assertEquals("create_note", PluginActionPolicy.parse(response()).type)
        assertEquals("show_notification", PluginActionPolicy.parse(response("show_notification")).type)
    }

    @Test fun rejectsUnverifiedExecutableAndUnsupportedActions() {
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(response().put("verified", false)) }
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(response().put("codeExecution", true)) }
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(response().put("action", JSONObject().put("type", "shell_exec"))) }
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(response().put("capabilities", JSONArray())) }
    }

    @Test fun acceptsSafeClipboardAndHttpsActionsAndRejectsUnsafeLinks() {
        val copy = response("copy_text").put("action", JSONObject().put("type", "copy_text").put("title", "Copy").put("body", "Approved text"))
        assertEquals("copy_text", PluginActionPolicy.parse(copy).type)
        val link = response("open_https_url").put("action", JSONObject().put("type", "open_https_url").put("title", "Docs").put("url", "https://developer.android.com"))
        assertEquals("open_https_url", PluginActionPolicy.parse(link).type)
        for (url in listOf("http://example.com", "https://localhost", "https://127.0.0.1", "https://user:pass@example.com")) {
            val bad = response("open_https_url").put("action", JSONObject().put("type", "open_https_url").put("title", "Bad").put("url", url))
            assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(bad) }
        }
    }

    @Test fun rejectsHiddenControlsInPluginNamesTitlesAndBodies() {
        assertFalse(isSafePluginText("Sample\u202ENotes", 120))
        assertFalse(isSafePluginText("Hello\u2066", 80))
        assertFalse(isSafePluginText("bad\u0000body", 4000, allowMultiline = true))
        assertTrue(isSafePluginText("line one\nline two", 4000, allowMultiline = true))
        val badName = response().put("pluginName", "Sample\u202ENotes")
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(badName) }
        val badTitle = response().put(
            "action", JSONObject().put("type", "create_note").put("title", "Hello\u202E").put("body", "safe")
        )
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(badTitle) }
        val badBody = response().put(
            "action", JSONObject().put("type", "create_note").put("title", "Hello").put("body", "bad\u0000body")
        )
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(badBody) }
    }

    @Test fun rejectsPrivateAndAmbiguousPluginUrlAuthorities() {
        for (url in listOf(
            "https://printer.home.arpa",
            "https://service.corp",
            "https://service.intranet",
            "https://hidden.onion",
            "https://developer.android.com:",
            "https://developer.android.com/#",
            "https://developer\\.android.com"
        )) {
            val bad = response("open_https_url").put(
                "action", JSONObject().put("type", "open_https_url").put("title", "Docs").put("url", url)
            )
            assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(bad) }
        }
    }

    @Test fun bindsGatewayAuthorizationToTheExactUserSelectedAction() {
        assertEquals(0, PluginActionPolicy.parse(response(), expectedActionIndex = 0).actionIndex)
        assertThrows(IllegalArgumentException::class.java) {
            PluginActionPolicy.parse(response().put("actionIndex", 1), expectedActionIndex = 0)
        }
    }

    @Test fun bindsAuthorizationToTheSignedPluginIdentityAndVersion() {
        assertEquals(
            "create_note",
            PluginActionPolicy.parse(
                response(), expectedPluginId = "sample.notes", expectedVersion = "1.0.0"
            ).type
        )
        assertThrows(IllegalArgumentException::class.java) {
            PluginActionPolicy.parse(response(), expectedPluginId = "other.plugin")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PluginActionPolicy.parse(response(), expectedVersion = "2.0.0")
        }
    }

    @Test fun rejectsUnknownDuplicateAndOversizedCapabilitySets() {
        val unknown = response().put("capabilities", JSONArray().put("create_note").put("shell"))
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(unknown) }
        val duplicate = response().put("capabilities", JSONArray().put("create_note").put("create_note"))
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(duplicate) }
    }

    @Test fun rejectsPluginUrlsWithSecretQueriesLocalHostsOrNonstandardPorts() {
        val blockedUrls = listOf(
            "https://127.1", "https://2130706433", "https://0x7f000001",
            "https://0177.0.0.1", "https://192.168.1.1",
            "https://docs.example.com:8443/page",
            "https://service.internal/page",
            "https://docs.example.com/page?access_token=abc",
            "https://docs.example.com/page?api_key=abc",
            "https://docs.example.com/page?session=abc",
            "https://docs.example.com/page?state=abc",
            "https://docs.example.com/page?nonce=abc",
            "https://docs.example.com/page?jwt=abc"
        )
        blockedUrls.forEach { url ->
            val response = response("open_https_url").put(
                "action", JSONObject().put("type", "open_https_url").put("title", "Docs").put("url", url)
            )
            assertThrows("Must reject $url", IllegalArgumentException::class.java) {
                PluginActionPolicy.parse(response)
            }
        }
    }

    @Test fun rejectsInvalidIdentityAndActionBounds() {
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(response().put("pluginId", "../bad")) }
        assertThrows(IllegalArgumentException::class.java) { PluginActionPolicy.parse(response().put("actionIndex", -1)) }
        assertThrows(IllegalArgumentException::class.java) {
            PluginActionPolicy.parse(response().put("action", JSONObject().put("type", "create_note").put("title", "").put("body", "x")))
        }
    }
}
