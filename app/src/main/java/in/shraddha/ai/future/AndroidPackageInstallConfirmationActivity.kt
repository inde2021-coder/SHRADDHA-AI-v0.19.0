package `in`.shraddha.ai.future

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle

/**
 * Foreground trampoline opened only by the user's notification tap.
 * The nested confirmation intent is supplied by Android PackageInstaller.
 */
class AndroidPackageInstallConfirmationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val confirmation = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_CONFIRMATION_INTENT, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_CONFIRMATION_INTENT) as? Intent
        }
        if (confirmation == null) {
            finish()
            return
        }
        confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(confirmation)
        } finally {
            finish()
        }
    }

    companion object {
        const val EXTRA_CONFIRMATION_INTENT = "android.package.install.confirmation"
    }
}
