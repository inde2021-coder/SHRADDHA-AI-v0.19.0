package `in`.shraddha.ai.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteActionRequestPolicyTest {
    @Test fun acceptsOnlyActionsImplementedByAndroidAccessibilityService() {
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "home")))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "back")))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "scroll")))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "scroll", "amount" to 5)))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "scroll", "amount" to -5)))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "scroll", "amount" to 0)))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "scroll", "amount" to 6)))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "scroll", "amount" to Double.NaN)))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "tap", "x" to 0.5, "y" to 1.0)))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "swipe", "x1" to 0.1, "y1" to 0.2, "x2" to 0.8, "y2" to 0.9)))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "type", "text" to "Hello")))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "click_text", "text" to "Continue")))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "open_app", "appName" to "Chrome")))
    }

    @Test fun acceptsOnlyScopedWindowsWorkspaceActions() {
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "workspace_list", "path" to "Downloads")))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "workspace_read", "path" to "Documents/notes.txt")))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "workspace_create", "path" to "Documents/new.txt", "content" to "नमस्ते")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "workspace_read", "path" to "../secret.txt")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "workspace_create", "path" to "C:/Windows/x.txt", "content" to "x")))
    }

    @Test fun workspaceCreateRespectsSharedEnvelopeByteLimit() {
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf(
            "kind" to "workspace_create", "path" to "Documents/new.txt", "content" to "x".repeat(3000)
        )))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf(
            "kind" to "workspace_create", "path" to "Documents/new.txt", "content" to "x".repeat(3001)
        )))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf(
            "kind" to "workspace_create", "path" to "Documents/new.txt", "content" to "न".repeat(1001)
        )))
    }

    @Test fun acceptsReadOnlyBrowserPageInspection() {
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_read")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_read", "script" to "anything")))
    }

    @Test fun acceptsOnlyBoundedVisiblePageExtractionTopics() {
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_extract", "topics" to listOf("price", "date"))))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_extract", "topics" to listOf("password"))))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_extract", "topics" to emptyList<String>())))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_extract", "topics" to listOf("price", "price"))))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_extract", "topics" to listOf("price"), "script" to "x")))
    }

    @Test fun acceptsOnlySafeBrowserTextFieldEntry() {
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_fill", "label" to "Title", "value" to "Release notes")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_fill", "label" to "Password", "value" to "secret")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_fill", "label" to "Title", "value" to "OTP 123456")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_fill", "label" to "Title", "value" to "x".repeat(2001))))
    }

    @Test fun acceptsOnlyPublicCredentialFreeHttpsBrowserWorkspaceTargets() {
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_workspace", "url" to "https://github.com")))
        for (url in listOf(
            "http://github.com",
            "https://user@github.com",
            "https://127.0.0.1",
            "https://[::1]",
            "https://localhost",
            "https://localhost.",
            "https://printer.local",
            "https://printer.local.",
            "https://intranet.localhost",
            "https://2130706433",
            "https://127.1",
            "https://0x7f000001",
            "https://0177.0.0.1",
            "https://example.com/?access_token=secret",
            "https://example.com/?code=secret",
            "https://example.com/?session=secret",
            "https://example.com/path\u202Ehidden",
            "https://example.com/?safe=one\u2066two",
            "https://example.com:",
            "https://example.com:/path",
            "https://example.com..",
            "https://printer.lan",
            "https://machine.home",
            "https://printer.home.arpa",
            "https://host.example",
            "https://example.com/?safe=access%5Ftoken%3Dsecret",
            "https://example.com/?safe=one%26otp%3D123456"
        )) {
            assertFalse("Should reject unsafe browser URL: $url",
                RemoteActionRequestPolicy.isValid(mapOf("kind" to "browser_workspace", "url" to url)))
        }
    }

    @Test fun rejectsUnsupportedKindsAndUnknownFields() {
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "power", "operation" to "shutdown")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "shell", "command" to "whoami")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "home", "extra" to true)))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "tap", "x" to 0.5)))
    }

    @Test fun rejectsOutOfRangeAndNonFiniteCoordinates() {
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "tap", "x" to -0.1, "y" to 0.5)))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "tap", "x" to Double.NaN, "y" to 0.5)))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "swipe", "x1" to 0.1, "y1" to 0.2, "x2" to 1.1, "y2" to 0.9)))
    }

    @Test fun blocksSensitiveTextAndUnsafeAppNames() {
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "type", "text" to "enter your OTP 123456")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "type", "text" to "UPI PIN")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "open_app", "appName" to "../cmd.exe")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "open_app", "appName" to "C:/Windows")))
    }

    @Test fun alignsBroadFinancialTermsWithWindowsCompanionSecretPolicy() {
        listOf("bank", "payment", "account", "card", "UPI", "PIN").forEach { value ->
            assertFalse("Sensitive financial term must be blocked: $value",
                RemoteActionRequestPolicy.isValid(mapOf("kind" to "type", "text" to value)))
        }
    }

    @Test fun rejectsUnicodeAndSpacingObfuscatedSecretsOnAndroidReceiver() {
        val blocked = listOf(
            "o\u200Btp 123456",
            "p a s s w o r d example",
            "o t p 123456",
            "U P I PIN 1234",
            "security code 123456",
            "recovery phrase words here",
            "secret key abcdef",
            "यह ओटीपी 654321 है",
            "पासवर्ड बदलें",
            "यह कैप्चा 123456 है"
        )
        blocked.forEach { value ->
            assertFalse("Should reject sensitive text: $value",
                RemoteActionRequestPolicy.isValid(mapOf("kind" to "type", "text" to value)))
        }
    }

    @Test fun rejectsControlAndBidiCharactersInRemoteTextPayloads() {
        listOf("pass\u0000word", "pass\u202Eword", "safe\u2066text").forEach { value ->
            assertFalse("Invisible control characters must be rejected",
                RemoteActionRequestPolicy.isValid(mapOf("kind" to "type", "text" to value)))
        }
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf(
            "kind" to "browser_fill", "label" to "Title\u202E", "value" to "Release notes"
        )))
    }

    @Test fun blocksRemoteBrowserFillForFinancialAndNationalIdentifierFields() {
        listOf("Bank account number", "UPI ID", "Card number", "Wallet", "IFSC code", "Aadhaar number", "PAN number").forEach { label ->
            assertFalse("Sensitive field label must be rejected: $label",
                RemoteActionRequestPolicy.isValid(
                    mapOf("kind" to "browser_fill", "label" to label, "value" to "example")
                ))
        }
    }

    @Test fun remoteClickTextCannotTargetSecretsOrDestructiveControls() {
        listOf("Password", "OTP", "Send", "Pay now", "Delete", "Publish", "Share").forEach { label ->
            assertFalse("Remote click must not activate protected control: $label",
                RemoteActionRequestPolicy.isValid(mapOf("kind" to "click_text", "text" to label)))
        }
        assertTrue(RemoteActionRequestPolicy.isValid(
            mapOf("kind" to "click_text", "text" to "Continue")
        ))
    }

    @Test fun acceptsStrictWindowsAdapterPayloadsWithPostconditionFields() {
        assertTrue(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "click_text", "text" to "Send", "expectedVisibleText" to "Namaste",
            "requiredContextText" to "Rahul", "expectedMessageText" to "Namaste",
            "explicitlyAuthorizedByUser" to true
        )))
        assertTrue(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "type", "target" to "Search", "text" to "weather"
        )))
        assertTrue(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "scroll", "amount" to -3, "expectedVisibleText" to "Next results"
        )))
        assertTrue(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "swipe", "x1" to 0.5, "y1" to 0.78, "x2" to 0.5, "y2" to 0.22,
            "expectedVisibleText" to "Top section"
        )))
        assertTrue(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "home", "expectedVisibleText" to "Recycle Bin"
        )))
    }

    @Test fun rejectsUnsafeOrAmbiguousWindowsAdapterPayloads() {
        assertFalse(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "type", "target" to "Password", "text" to "secret"
        )))
        assertFalse(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "click_text", "text" to "Send", "expectedVisibleText" to "Namaste",
            "requiredContextText" to "Rahul", "expectedMessageText" to "Namaste",
            "explicitlyAuthorizedByUser" to false
        )))
        assertFalse(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "click_text", "text" to "Send", "expectedVisibleText" to "OTP 123456",
            "requiredContextText" to "", "expectedMessageText" to "hello",
            "explicitlyAuthorizedByUser" to true
        )))
        assertFalse(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "scroll", "amount" to 0, "expectedVisibleText" to "Results"
        )))
        assertFalse(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "scroll", "amount" to 99, "expectedVisibleText" to "Results"
        )))
        assertFalse(RemoteActionRequestPolicy.isValidWindowsAction(mapOf(
            "kind" to "home", "expectedVisibleText" to "Home", "script" to "malicious"
        )))
    }

    @Test fun enforcesTextAndAppNameBounds() {
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "type", "text" to " ")))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "click_text", "text" to "x".repeat(121))))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf("kind" to "open_app", "appName" to "x".repeat(81))))
    }
    @Test fun rejectsHiddenControlsInAppNamesAndWorkspaceDocuments() {
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf(
            "kind" to "open_app", "appName" to "Chrome\u202E"
        )))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf(
            "kind" to "workspace_create", "path" to "Documents/notes.txt", "content" to "safe\u202Ehidden"
        )))
        assertFalse(RemoteActionRequestPolicy.isValid(mapOf(
            "kind" to "workspace_create", "path" to "Documents/notes.txt", "content" to "bad\u0000text"
        )))
        assertTrue(RemoteActionRequestPolicy.isValid(mapOf(
            "kind" to "workspace_create", "path" to "Documents/notes.txt", "content" to "line one\nline two"
        )))
    }

}
