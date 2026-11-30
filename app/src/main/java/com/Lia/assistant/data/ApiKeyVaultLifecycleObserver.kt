package com.Lia.assistant.data

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Clears the in-memory password-derived API-key wrapping key when the app process
 * moves to the background. The vault must be explicitly unlocked again on return.
 */
class ApiKeyVaultLifecycleObserver : DefaultLifecycleObserver {
    override fun onStop(owner: LifecycleOwner) {
        PasswordProtectedApiKeyVault.lock()
    }
}
