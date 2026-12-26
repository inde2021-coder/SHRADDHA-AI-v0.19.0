package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidSignedReleaseDownloaderInstrumentedTest {
    @Test fun rejectsNonHttpsManifestEndpointBeforeAnyNetworkRequest() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = AndroidSignedReleaseManager(
            context,
            mapOf("test-root" to java.security.KeyPairGenerator.getInstance("RSA")
                .apply { initialize(2048) }.generateKeyPair().public.encoded)
        )
        assertThrows(IllegalArgumentException::class.java) {
            AndroidSignedReleaseDownloader(context, manager, "http://updates.example.test/manifest.json")
        }
    }

    @Test fun rejectsManifestUrlWithEmbeddedCredentialsOrFragment() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = AndroidSignedReleaseManager(
            context,
            mapOf("test-root" to java.security.KeyPairGenerator.getInstance("RSA")
                .apply { initialize(2048) }.generateKeyPair().public.encoded)
        )
        assertThrows(IllegalArgumentException::class.java) {
            AndroidSignedReleaseDownloader(context, manager, "https://user:secret@updates.example.test/manifest.json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AndroidSignedReleaseDownloader(context, manager, "https://updates.example.test/manifest.json#latest")
        }
    }
}
