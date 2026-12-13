package com.Lia.assistant.data

import org.junit.Assert.assertThrows
import org.junit.Test

class ApiKeyStoreTest {
    @Test fun missingKeystoreKeyCannotBeReplacedWhileEncryptedGeminiKeyDataExists() {
        ApiKeyStore.requireFreshKeyAllowed(hasCiphertext = false, hasIv = false)
        assertThrows(IllegalArgumentException::class.java) {
            ApiKeyStore.requireFreshKeyAllowed(hasCiphertext = true, hasIv = false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ApiKeyStore.requireFreshKeyAllowed(hasCiphertext = false, hasIv = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ApiKeyStore.requireFreshKeyAllowed(hasCiphertext = true, hasIv = true)
        }
    }
}
