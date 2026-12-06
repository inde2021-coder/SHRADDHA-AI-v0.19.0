package com.Lia.assistant.ui.screens.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcCommandInterpreterTest {
    @Test fun parsesBoundedEnglishAndHindiMultiStepPcWorkflows() {
        val english = PcCommandInterpreter.parsePlan(
            "Open Chrome and then press alt tab; type https://example.com"
        ).getOrThrow()
        assertEquals(3, english.size)
        assertEquals("open_app", english[0].getString("kind"))
        assertEquals("key_press", english[1].getString("kind"))
        assertEquals("type", english[2].getString("kind"))

        val hindi = PcCommandInterpreter.parsePlan("डेस्कटॉप दिखाओ फिर वापस जाओ").getOrThrow()
        assertEquals(listOf("home", "back"), hindi.map { it.getString("kind") })
    }

    @Test fun rejectsDuplicateAndOversizedPcWorkflowSteps() {
        assertFalse(PcCommandInterpreter.parsePlan("home then home").isSuccess)
        assertFalse(PcCommandInterpreter.parsePlan(
            "home then back then home then back then home then back then home then back then home"
        ).isSuccess)
        assertFalse(PcCommandInterpreter.parsePlan("home; ; back").isSuccess)
    }

    @Test fun parsesEnglishAndHindiDesktopCommands() {
        assertEquals("home", PcCommandInterpreter.parse("desktop").getOrThrow().getString("kind"))
        assertEquals("home", PcCommandInterpreter.parse("डेस्कटॉप दिखाओ").getOrThrow().getString("kind"))
        assertEquals("back", PcCommandInterpreter.parse("वापस जाओ").getOrThrow().getString("kind"))
    }

    @Test fun parsesOpenTypeScrollAndHardwareCommands() {
        assertEquals("Notepad", PcCommandInterpreter.parse("Open Notepad").getOrThrow().getString("appName"))
        assertEquals("नमस्ते", PcCommandInterpreter.parse("लिखो नमस्ते").getOrThrow().getString("text"))
        assertEquals(-5, PcCommandInterpreter.parse("scroll down").getOrThrow().getInt("amount"))
        val volume = PcCommandInterpreter.parse("volume 40").getOrThrow()
        assertEquals("system_control", volume.getString("kind"))
        assertEquals("set_volume", volume.getString("command"))
        assertEquals(40, volume.getInt("value"))
        val brightness = PcCommandInterpreter.parse("brightness 40").getOrThrow()
        assertEquals("system_control", brightness.getString("kind"))
        assertEquals("set_brightness", brightness.getString("command"))
        assertEquals(40, brightness.getInt("value"))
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

    @Test fun parsesHindiAndEnglishDoubleAndRightClickCommandsWithBoundedCoordinates() {
        val doubleClick = PcCommandInterpreter.parse("double click at 50,40").getOrThrow()
        assertEquals("double_click", doubleClick.getString("kind"))
        assertEquals(0.5, doubleClick.getDouble("x"), 0.0001)
        assertEquals(0.4, doubleClick.getDouble("y"), 0.0001)

        val rightClick = PcCommandInterpreter.parse("राइट क्लिक 25 75").getOrThrow()
        assertEquals("right_click", rightClick.getString("kind"))
        assertEquals(0.25, rightClick.getDouble("x"), 0.0001)
        assertEquals(0.75, rightClick.getDouble("y"), 0.0001)
        assertTrue(PcCommandInterpreter.parse("double click 101 20").isFailure)
        assertTrue(PcCommandInterpreter.parse("right click 20 -1").isFailure)
    }

    @Test fun parsesTextTargetedDoubleAndRightClickCommands() {
        val doubleClick = PcCommandInterpreter.parse("double click text Open Settings").getOrThrow()
        assertEquals("ocr_double_click", doubleClick.getString("kind"))
        assertEquals("Open Settings", doubleClick.getString("label"))
        val rightClick = PcCommandInterpreter.parse("टेक्स्ट पर राइट क्लिक करो More options").getOrThrow()
        assertEquals("ocr_right_click", rightClick.getString("kind"))
        assertEquals("More options", rightClick.getString("label"))
        assertTrue(PcCommandInterpreter.parse("right click text OTP").isFailure)
        assertTrue(PcCommandInterpreter.parse("double click text ${"x".repeat(101)}").isFailure)
    }

    @Test fun parsesHindiAndEnglishDragGesturesWithBoundedCoordinates() {
        val english = PcCommandInterpreter.parse("drag from 10,20 to 80,90").getOrThrow()
        assertEquals("swipe", english.getString("kind"))
        assertEquals(0.1, english.getDouble("x1"), 0.0001)
        assertEquals(0.2, english.getDouble("y1"), 0.0001)
        assertEquals(0.8, english.getDouble("x2"), 0.0001)
        assertEquals(0.9, english.getDouble("y2"), 0.0001)

        val hindi = PcCommandInterpreter.parse("खींचो 5 15 तक 75 85").getOrThrow()
        assertEquals("swipe", hindi.getString("kind"))
        assertEquals(0.05, hindi.getDouble("x1"), 0.0001)
        assertEquals(0.85, hindi.getDouble("y2"), 0.0001)
        assertTrue(PcCommandInterpreter.parse("drag 5,10 to 120,20").isFailure)
    }

    @Test fun allowsLongBoundedPcPlansAndRejectsPlansAboveThirtyTwoSteps() {
        val commands = (1..12).joinToString("; ") { "brightness $it" }
        assertTrue(PcCommandInterpreter.parsePlan(commands).isSuccess)
        val tooMany = (1..33).joinToString("; ") { "brightness $it" }
        assertTrue(PcCommandInterpreter.parsePlan(tooMany).isFailure)
        assertTrue(PcCommandInterpreter.parsePlan("home; back", maxSteps = 1).isFailure)
    }

    @Test fun parsesTextTargetedDragCommandsAndRejectsSensitiveOrSameTargets() {
        val english = PcCommandInterpreter.parse("drag text File A to text Folder B").getOrThrow()
        assertEquals("ocr_drag", english.getString("kind"))
        assertEquals("File A", english.getString("source_label"))
        assertEquals("Folder B", english.getString("target_label"))
        val hindi = PcCommandInterpreter.parse("टेक्स्ट खींचो Document पर Destination").getOrThrow()
        assertEquals("ocr_drag", hindi.getString("kind"))
        assertEquals("Document", hindi.getString("source_label"))
        assertEquals("Destination", hindi.getString("target_label"))
        assertTrue(PcCommandInterpreter.parse("drag text OTP to text Folder").isFailure)
        assertTrue(PcCommandInterpreter.parse("drag text Same to text same").isFailure)
    }

    @Test fun parsesBrowserPageReadCommand() {
        assertEquals("ocr", PcCommandInterpreter.parse("पेज पढ़ो").getOrThrow().getString("kind"))
        assertEquals("ocr", PcCommandInterpreter.parse("read current page").getOrThrow().getString("kind"))
    }

    @Test fun parsesHindiAndEnglishGuardedBrowserFieldEntry() {
        val english = PcCommandInterpreter.parse("fill field Title with Deployment notes").getOrThrow()
        assertEquals("browser_fill", english.getString("kind"))
        assertEquals("Title", english.getString("label"))
        assertEquals("Deployment notes", english.getString("value"))
        val hindi = PcCommandInterpreter.parse("फील्ड Title में मेरी रिपोर्ट भरो").getOrThrow()
        assertEquals("browser_fill", hindi.getString("kind"))
        assertEquals("मेरी रिपोर्ट", hindi.getString("value"))
        assertFalse(PcCommandInterpreter.parse("fill field Password with secret").isSuccess)
    }

    @Test fun parsesBrowserDropdownCheckboxAndRadioCommandsInEnglishAndHindi() {
        val dropdown = PcCommandInterpreter.parse("select dropdown Country to India").getOrThrow()
        assertEquals("browser_choice", dropdown.getString("kind"))
        assertEquals("dropdown", dropdown.getString("control"))
        assertEquals("Country", dropdown.getString("label"))
        assertEquals("India", dropdown.getString("choice"))

        val hindiDropdown = PcCommandInterpreter.parse("dropdown देश में भारत चुनो").getOrThrow()
        assertEquals("dropdown", hindiDropdown.getString("control"))
        assertEquals("देश", hindiDropdown.getString("label"))
        assertEquals("भारत", hindiDropdown.getString("choice"))

        val checked = PcCommandInterpreter.parse("check checkbox Email updates").getOrThrow()
        assertEquals("check", checked.getString("choice"))
        val unchecked = PcCommandInterpreter.parse("uncheck checkbox Email updates").getOrThrow()
        assertEquals("uncheck", unchecked.getString("choice"))

        val hindiCheck = PcCommandInterpreter.parse("checkbox ईमेल अपडेट चालू करो").getOrThrow()
        assertEquals("check", hindiCheck.getString("choice"))
        val hindiUncheck = PcCommandInterpreter.parse("checkbox ईमेल अपडेट बंद करो").getOrThrow()
        assertEquals("uncheck", hindiUncheck.getString("choice"))

        val radio = PcCommandInterpreter.parse("select radio Female").getOrThrow()
        assertEquals("radio", radio.getString("control"))
        assertEquals("select", radio.getString("choice"))
        val hindiRadio = PcCommandInterpreter.parse("radio महिला चुनो").getOrThrow()
        assertEquals("radio", hindiRadio.getString("control"))
    }

    @Test fun browserChoiceCommandsRejectSecretLabelsAndValues() {
        assertTrue(PcCommandInterpreter.parse("select dropdown OTP to 123456").isFailure)
        assertTrue(PcCommandInterpreter.parse("check checkbox verification code").isFailure)
    }

    @Test fun parsesNaturalLanguageVisiblePageFactExtraction() {
        val price = PcCommandInterpreter.parse("extract price from page").getOrThrow()
        assertEquals("browser_extract", price.getString("kind"))
        assertEquals("price", price.getJSONArray("topics").getString(0))
        val hindi = PcCommandInterpreter.parse("इस पेज से कीमत तारीख और संपर्क निकालो").getOrThrow()
        assertEquals("browser_extract", hindi.getString("kind"))
        assertEquals(3, hindi.getJSONArray("topics").length())
        assertEquals("date", PcCommandInterpreter.parse("निकालो date").getOrThrow().getJSONArray("topics").getString(0))
        assertEquals("summary", PcCommandInterpreter.parse("extract summary from page").getOrThrow().getJSONArray("topics").getString(0))
    }

    @Test fun parsesWindowsWorkspaceListReadAndCreateCommands() {
        val list = PcCommandInterpreter.parse("list files in Downloads").getOrThrow()
        assertEquals("file_list", list.getString("kind"))
        assertEquals("Downloads", list.getString("path"))
        val read = PcCommandInterpreter.parse("read document Documents/notes.txt").getOrThrow()
        assertEquals("file_read", read.getString("kind"))
        val create = PcCommandInterpreter.parse("create document Documents/new.txt content नमस्ते").getOrThrow()
        assertEquals("file_write", create.getString("kind"))
        assertEquals(false, create.getBoolean("overwrite"))
        assertEquals("नमस्ते", create.getString("content"))
        assertFalse(PcCommandInterpreter.parse("read document ../secret.txt").isSuccess)
    }

    @Test fun parsesApprovedWindowsFileCopyAndMoveCommands() {
        val copy = PcCommandInterpreter.parse(
            "copy file Downloads/invoice.pdf to Documents/invoice.pdf"
        ).getOrThrow()
        assertEquals("file_manage", copy.getString("kind"))
        assertEquals("copy", copy.getString("operation"))
        assertEquals("Downloads/invoice.pdf", copy.getString("path"))
        assertEquals("Documents/invoice.pdf", copy.getString("destination"))

        val move = PcCommandInterpreter.parse(
            "फाइल Documents/notes.txt को Desktop/notes.txt में मूव करो"
        ).getOrThrow()
        assertEquals("file_manage", move.getString("kind"))
        assertEquals("move", move.getString("operation"))
        assertEquals("Documents/notes.txt", move.getString("path"))
        assertEquals("Desktop/notes.txt", move.getString("destination"))

        assertFalse(PcCommandInterpreter.parse("copy file ../secret.txt to Documents/a.txt").isSuccess)
        assertFalse(PcCommandInterpreter.parse("move file Documents/a.txt to C:/Windows/a.txt").isSuccess)
        val workflow = PcCommandInterpreter.parsePlan(
            "copy file Downloads/invoice.pdf to Documents/invoice.pdf then list files in Documents"
        ).getOrThrow()
        assertEquals(listOf("file_manage", "file_list"), workflow.map { it.getString("kind") })
    }

    @Test fun parsesApprovedWindowsFileAndFolderCommands() {
        val file = PcCommandInterpreter.parse("open file Reports/summary.pdf").getOrThrow()
        assertEquals("file_open", file.getString("kind"))
        assertEquals("Reports/summary.pdf", file.getString("path"))
        val folder = PcCommandInterpreter.parse("फ़ोल्डर खोलो Projects").getOrThrow()
        assertEquals("folder_open", folder.getString("kind"))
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

    @Test fun parsesNaturalHindiEnglishBrowserNavigationAndSearchSafely() {
        val open = PcCommandInterpreter.parse("website kholo example.com").getOrThrow()
        assertEquals("browser_open", open.getString("kind"))
        assertEquals("https://example.com", open.getString("url"))

        val hindi = PcCommandInterpreter.parse("वेब पर खोजो tent house booking").getOrThrow()
        assertEquals("browser_open", hindi.getString("kind"))
        assertEquals("https://www.google.com/search?q=tent+house+booking", hindi.getString("url"))

        val english = PcCommandInterpreter.parse("search the web for Shraddha AI").getOrThrow()
        assertEquals("https://www.google.com/search?q=Shraddha+AI", english.getString("url"))

        assertFalse(PcCommandInterpreter.parse("go to http://example.com").isSuccess)
        assertFalse(PcCommandInterpreter.parse("go to https://127.0.0.1").isSuccess)
        assertFalse(PcCommandInterpreter.parse("go to https://example.com/?access_token=secret").isSuccess)
        assertFalse(PcCommandInterpreter.parse("go to https://example.com/?code=secret").isSuccess)
        assertFalse(PcCommandInterpreter.parse("go to https://example.com/#session=secret").isSuccess)
        assertFalse(PcCommandInterpreter.parse("search for OTP 123456").isSuccess)
    }

    @Test fun routesCommonWebsiteCommandsToVisibleBrowserWorkspace() {
        val github = PcCommandInterpreter.parse("GitHub kholo").getOrThrow()
        assertEquals("browser_open", github.getString("kind"))
        assertEquals("https://github.com", github.getString("url"))
        val vercel = PcCommandInterpreter.parse("open Vercel").getOrThrow()
        assertEquals("https://vercel.com/dashboard", vercel.getString("url"))
        val workspace = PcCommandInterpreter.parse("website workspace खोलो").getOrThrow()
        assertEquals("browser_open", workspace.getString("kind"))
    }

    @Test fun routesGitHubRepositorySectionsFromEnglishAndHindiCommands() {
        val base = "https://github.com/inde2021-coder/SHRADDHA-AI-v0.19.0"
        assertEquals(base, PcCommandInterpreter.parse("open GitHub repo").getOrThrow().getString("url"))
        assertEquals("$base/issues", PcCommandInterpreter.parse("GitHub issues खोलो").getOrThrow().getString("url"))
        assertEquals("$base/pulls", PcCommandInterpreter.parse("open GitHub pull requests").getOrThrow().getString("url"))
        assertEquals("$base/branches", PcCommandInterpreter.parse("branches खोलो").getOrThrow().getString("url"))
        assertEquals("$base/actions", PcCommandInterpreter.parse("GitHub actions खोलो").getOrThrow().getString("url"))
        assertEquals("https://vercel.com/dashboard", PcCommandInterpreter.parse("Vercel dashboard खोलो").getOrThrow().getString("url"))
        assertEquals("https://vercel.com/dashboard", PcCommandInterpreter.parse("open Vercel projects").getOrThrow().getString("url"))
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
        val parsed = listOf("home", "back", "scroll up", "open Calculator", "type hello", "volume 20")
            .map { PcCommandInterpreter.parse(it).getOrThrow() }
        assertTrue(parsed.map { it.getString("kind") }.all {
            it in setOf("home", "back", "scroll", "open_app", "type", "system_control")
        })
        assertEquals("set_volume", parsed.last().getString("command"))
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
}
