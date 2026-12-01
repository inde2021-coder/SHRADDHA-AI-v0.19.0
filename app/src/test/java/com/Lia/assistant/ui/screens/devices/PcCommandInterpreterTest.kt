package com.Lia.assistant.ui.screens.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcCommandInterpreterTest {
    @Test fun parsesEnglishAndHindiDesktopCommands() {
        assertEquals("home", PcCommandInterpreter.parse("desktop").getOrThrow().getString("kind"))
        assertEquals("home", PcCommandInterpreter.parse("डेस्कटॉप दिखाओ").getOrThrow().getString("kind"))
        assertEquals("back", PcCommandInterpreter.parse("वापस जाओ").getOrThrow().getString("kind"))
    }

    @Test fun parsesOpenTypeScrollAndHardwareCommands() {
        assertEquals("Notepad", PcCommandInterpreter.parse("Open Notepad").getOrThrow().getString("appName"))
        assertEquals("नमस्ते", PcCommandInterpreter.parse("लिखो नमस्ते").getOrThrow().getString("text"))
        assertEquals(-5, PcCommandInterpreter.parse("scroll down").getOrThrow().getInt("amount"))
        assertEquals(40, PcCommandInterpreter.parse("volume 40").getOrThrow().getInt("percent"))
        assertEquals("hardware_status", PcCommandInterpreter.parse("PC status").getOrThrow().getString("kind"))
    }

    @Test fun parsesScreenOcrAndExactTextClickCommands() {
        assertEquals("ocr", PcCommandInterpreter.parse("read screen").getOrThrow().getString("kind"))
        assertEquals("ocr", PcCommandInterpreter.parse("स्क्रीन पढ़ो").getOrThrow().getString("kind"))
        val click = PcCommandInterpreter.parse("click text Save").getOrThrow()
        assertEquals("click_text", click.getString("kind"))
        assertEquals("Save", click.getString("text"))
        assertEquals("Submit", PcCommandInterpreter.parse("बटन दबाओ Submit").getOrThrow().getString("text"))
    }

    @Test fun parsesApprovedWindowsFileAndFolderCommands() {
        val file = PcCommandInterpreter.parse("open file Reports/summary.pdf").getOrThrow()
        assertEquals("open_file", file.getString("kind"))
        assertEquals("Reports/summary.pdf", file.getString("path"))
        val folder = PcCommandInterpreter.parse("फ़ोल्डर खोलो Projects").getOrThrow()
        assertEquals("open_folder", folder.getString("kind"))
        assertEquals("Projects", folder.getString("path"))
    }

    @Test fun rejectsWindowsAbsoluteAndTraversalPaths() {
        assertFalse(PcCommandInterpreter.parse("open file ../secret.txt").isSuccess)
        assertFalse(PcCommandInterpreter.parse("open file C:/Windows/win.ini").isSuccess)
        assertFalse(PcCommandInterpreter.parse("open folder //server/share").isSuccess)
    }
    @Test fun rejectsCaptchaAndVerificationSecretsFromTypedCommands() {
        assertFalse(PcCommandInterpreter.parse("type CAPTCHA 123456").isSuccess)
        assertFalse(PcCommandInterpreter.parse("type security code 123456").isSuccess)
        assertFalse(PcCommandInterpreter.parse("type secret key abcdef").isSuccess)
        assertFalse(PcCommandInterpreter.parse("type कैप्चा 123456").isSuccess)
    }

    @Test fun parsesPairedAkkpsWorkflowCommands() {
        val inspect = PcCommandInterpreter.parse("akkps map inspect").getOrThrow()
        assertEquals("akkps_workflow", inspect.getString("kind"))
        assertEquals("inspect_map", inspect.getString("operation"))
        val add = PcCommandInterpreter.parse("akkps awd add Drying events | Add row").getOrThrow()
        assertEquals("add_awd_row", add.getString("operation"))
        assertEquals("Drying events", add.getString("section"))
        val spokenAdd = PcCommandInterpreter.parse("akkps awd add Drying events button Add row").getOrThrow()
        assertEquals("add_awd_row", spokenAdd.getString("operation"))
        val autocomplete = PcCommandInterpreter.parse("akkps autocomplete Village | Jabalpur | Jabalpur").getOrThrow()
        assertEquals("autocomplete", autocomplete.getString("operation"))
        assertEquals("Jabalpur", autocomplete.getString("option"))
        val spokenAutocomplete = PcCommandInterpreter.parse("akkps autocomplete Village search Jabalpur choose Jabalpur").getOrThrow()
        assertEquals("Jabalpur", spokenAutocomplete.getString("option"))
        val draw = PcCommandInterpreter.parse("akkps map draw Draw polygon").getOrThrow()
        assertEquals("draw", draw.getString("tool"))
        val attach = PcCommandInterpreter.parse("akkps document attach Farmer photo").getOrThrow()
        assertEquals("attach_document", attach.getString("operation"))
        val upload = PcCommandInterpreter.parse("akkps boundary upload Upload boundary").getOrThrow()
        assertEquals("upload_boundary_kml", upload.getString("operation"))
        val reopen = PcCommandInterpreter.parse("akkps boundary reopen BOUNDARY-101").getOrThrow()
        assertEquals("reopen_plot_after_boundary_upload", reopen.getString("operation"))
        assertEquals("BOUNDARY-101", reopen.getString("record_id"))
    }

    @Test fun parsesAwdNewestRowJsonAndRejectsMalformedJson() {
        val parsed = PcCommandInterpreter.parse("akkps awd fill {\"Start date\":\"2026-11-28\"}").getOrThrow()
        assertEquals("fill_awd_row", parsed.getString("operation"))
        assertEquals("2026-11-28", parsed.getJSONObject("values").getString("Start date"))
        assertFalse(PcCommandInterpreter.parse("akkps awd fill {bad json}").isSuccess)
        assertFalse(PcCommandInterpreter.parse("akkps awd fill {\"Password\":\"do-not-send\"}").isSuccess)
        assertFalse(PcCommandInterpreter.parse("akkps awd fill {\"Remarks\":123}").isSuccess)
        assertFalse(PcCommandInterpreter.parse("akkps autocomplete Village | otp 123456 | otp 123456").isSuccess)
        val longValue = "x".repeat(700)
        val longCommand = "akkps awd fill {\n  \"Drying remarks\": \"$longValue\"\n}"
        val longParsed = PcCommandInterpreter.parse(longCommand).getOrThrow()
        assertEquals(longValue, longParsed.getJSONObject("values").getString("Drying remarks"))
    }

    @Test fun rejectsUnknownAndSensitiveCommands() {
        assertFalse(PcCommandInterpreter.parse("do anything").isSuccess)
        assertFalse(PcCommandInterpreter.parse("type my password 123").isSuccess)
        assertFalse(PcCommandInterpreter.parse("volume 140").isSuccess)
    }

    @Test fun onlyProducesProtocolAllowlistedActions() {
        val kinds = listOf("home", "back", "scroll up", "open Calculator", "type hello", "volume 20")
            .map { PcCommandInterpreter.parse(it).getOrThrow().getString("kind") }
        assertTrue(kinds.all { it in setOf("home", "back", "scroll", "open_app", "type", "set_volume") })
    }

    @Test fun parsesAkkpsBrowserCommands() {
        assertEquals("akkps_open", PcCommandInterpreter.parse("open AKKPS").getOrThrow().getString("kind"))
        assertEquals("akkps_runner", PcCommandInterpreter.parse("open AKKPS Runner").getOrThrow().getString("kind"))
        assertEquals("akkps_inspect", PcCommandInterpreter.parse("inspect runner").getOrThrow().getString("kind"))
        assertEquals("akkps_open", PcCommandInterpreter.parse("AKKPS खोलो").getOrThrow().getString("kind"))
        assertEquals("akkps_runner", PcCommandInterpreter.parse("Runner खोलो").getOrThrow().getString("kind"))
        assertEquals("akkps_inspect", PcCommandInterpreter.parse("AKKPS जांचो").getOrThrow().getString("kind"))
        assertEquals("akkps_module", PcCommandInterpreter.parse("open AKKPS Farmers").getOrThrow().getString("kind"))
        assertEquals("farmers", PcCommandInterpreter.parse("open AKKPS Farmers").getOrThrow().getString("module"))
        assertEquals("plots", PcCommandInterpreter.parse("AKKPS प्लॉट खोलो").getOrThrow().getString("module"))
        assertEquals("awd reports", PcCommandInterpreter.parse("open AKKPS AWD Reports").getOrThrow().getString("module"))
        assertEquals("profile", PcCommandInterpreter.parse("open AKKPS Profile").getOrThrow().getString("module"))
        assertEquals("data sync", PcCommandInterpreter.parse("open AKKPS Data Sync").getOrThrow().getString("module"))
    }

    @Test fun parsesOfficeWorkflowAndPreservesPlanJson() {
        val plan = """[{"op":"docx_create","destination":"Documents/report.docx","title":"Report","paragraphs":["Summary"]}]"""
        val parsed = PcCommandInterpreter.parse("office workflow $plan").getOrThrow()
        assertEquals("office_workflow", parsed.getString("kind"))
        assertEquals(plan, parsed.getString("plan_json"))
    }

    @Test fun rejectsInvalidOfficeWorkflowOperationsAndCredentialFields() {
        assertFalse(PcCommandInterpreter.parse("office workflow [{\"op\":\"run_shell\"}]").isSuccess)
        assertFalse(PcCommandInterpreter.parse("office workflow [{\"op\":\"docx_create\",\"token\":\"secret\"}]").isSuccess)
        assertFalse(PcCommandInterpreter.parse("office workflow [{\"op\":\"xlsx_create\",\"metadata\":{\"api_key\":\"secret\"}}]").isSuccess)
        assertFalse(PcCommandInterpreter.parse("office workflow []").isSuccess)
        assertFalse(PcCommandInterpreter.parse("office workflow {bad json}").isSuccess)
    }

    @Test fun parsesGitHubAndVercelWebsiteRequestsWithoutCredentials() {
        val github = PcCommandInterpreter.parse(
            """website request {"provider":"github","action":"create_issue","repo":"owner/repo","payload":{"title":"Bug","body":"Details"}}"""
        ).getOrThrow()
        assertEquals("website_operator", github.getString("kind"))
        assertTrue(github.getString("request_json").contains("\"create_issue\""))

        val vercel = PcCommandInterpreter.parse(
            """website request {"provider":"vercel","action":"deploy","project_id":"prj_123","repo_id":"12345","ref":"main","target":"preview"}"""
        ).getOrThrow()
        assertEquals("website_operator", vercel.getString("kind"))
        assertTrue(vercel.getString("request_json").contains("\"preview\""))
    }

    @Test fun rejectsUnsupportedWebsiteProvidersAndEmbeddedSecrets() {
        assertFalse(PcCommandInterpreter.parse(
            """website request {"provider":"instagram","action":"like"}"""
        ).isSuccess)
        assertFalse(PcCommandInterpreter.parse(
            """website request {"provider":"github","action":"create_issue","repo":"owner/repo","token":"do-not-send"}"""
        ).isSuccess)
        assertFalse(PcCommandInterpreter.parse(
            """website request {"provider":"vercel","action":"deploy","project_id":"p","repo_id":"123","ref":"main","api_key":"hidden"}"""
        ).isSuccess)
    }


    @Test fun parsesAndValidatesMultiSiteBrowserWorkflowPlans() {
        val plan = """{"hosts":["example.com","docs.example.org"],"steps":[{"op":"navigate","url":"https://example.com/start"},{"op":"wait_for","text":"Results loaded","timeout_ms":5000},{"op":"select","label":"Category","option":"Reports"},{"op":"extract_link","text":"Open documentation"},{"op":"navigate","url":"@step:4"},{"op":"inspect"},{"op":"fill","label":"Search query","value":"reviewed text"},{"op":"click","text":"Search"}]}"""
        val parsed = PcCommandInterpreter.parse("browser workflow $plan").getOrThrow()
        assertEquals("browser_workflow", parsed.getString("kind"))
        assertEquals(2, org.json.JSONObject(parsed.getString("request_json")).getJSONArray("hosts").length())
        assertEquals(8, org.json.JSONObject(parsed.getString("request_json")).getJSONArray("steps").length())
    }

    @Test fun rejectsUnsafeMultiSiteBrowserWorkflowPlans() {
        val invalid = listOf(
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"http://example.com"}]}""",
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"https://evil.example"}]}""",
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"https://user:pass@example.com"}]}""",
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"https://example.com"},{"op":"fill","label":"Password","value":"secret"}]}""",
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"https://example.com"},{"op":"fill","label":"Query","value":"@step:3"},{"op":"extract","label":"Reference"}]}""",
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"https://example.com"},{"op":"script","code":"alert(1)"}]}""",
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"https://example.com","headers":{"Authorization":"x"}}]}""",
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"https://example.com"},{"op":"extract","label":"OTP"}]}""",
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"https://example.com"},{"op":"fill","label":"Search","value":"OTP: 123456"}]}""",
            """{"hosts":["example.com"],"steps":[{"op":"navigate","url":"https://example.com"},{"op":"fill","label":"Search","value":"123456789012"}]}"""
        )
        invalid.forEach { assertFalse(PcCommandInterpreter.parse("browser workflow $it").isSuccess) }
        assertFalse(PcCommandInterpreter.parse("browser workflow {bad json}").isSuccess)
    }

    @Test fun parsesOfficeRecoveryListVoiceCommandsWithoutRecoveryId() {
        val english = PcCommandInterpreter.parse("show recoverable office workflows").getOrThrow()
        assertEquals("office_workflow_recoveries", english.getString("kind"))
        val hindi = PcCommandInterpreter.parse("ऑफिस रिकवरी सूची खोलो").getOrThrow()
        assertEquals("office_workflow_recoveries", hindi.getString("kind"))
        assertFalse(english.has("recovery_id"))
    }

    @Test fun parsesOnlyExactOfficeRecoveryIds() {
        val id = "a".repeat(64)
        val action = PcCommandInterpreter.parse("office workflow resume $id").getOrThrow()
        assertEquals("office_workflow_resume", action.getString("kind"))
        assertEquals(id, action.getString("recovery_id"))
        assertTrue(PcCommandInterpreter.parse("office workflow resume short-id").isFailure)
        assertFalse(PcCommandInterpreter.parse("office workflow resume ${"A".repeat(64)}").isSuccess)
    }
}
