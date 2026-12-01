package `in`.shraddha.ai.link

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteActionReplayGuardInstrumentedTest {
    private val fingerprint = "A1B2-C3D4-E5F6-0718-192A-3B4C-5D6E"

    @Test
    fun replayClaimSurvivesNewGuardInstanceAndProcessStyleRecreation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val oldV1 = prefs.getString("claims_v1", null)
        val oldV2 = prefs.getString("claims_v2", null)
        try {
            prefs.edit().putString("claims_v1", "[]").putString("claims_v2", "[]").commit()
            val first = RemoteActionReplayGuard()
            assertTrue(first.claimPersisted(context, "peer-instrumented", "action_1234567890", fingerprint))
            // A newly constructed guard models process recreation; persisted claim still blocks replay.
            val afterRestart = RemoteActionReplayGuard()
            assertFalse(afterRestart.claimPersisted(context, "peer-instrumented", "action_1234567890", fingerprint))
            assertTrue(afterRestart.claimPersisted(context, "other-peer", "action_1234567890", fingerprint))
        } finally {
            val edit = prefs.edit()
            if (oldV1 == null) edit.remove("claims_v1") else edit.putString("claims_v1", oldV1)
            if (oldV2 == null) edit.remove("claims_v2") else edit.putString("claims_v2", oldV2)
            edit.commit()
        }
    }

    @Test
    fun corruptReplayStoreFailsClosed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val oldV1 = prefs.getString("claims_v1", null)
        val oldV2 = prefs.getString("claims_v2", null)
        try {
            prefs.edit().putString("claims_v1", "[]").putString("claims_v2", "{broken").commit()
            assertFalse(RemoteActionReplayGuard().claimPersisted(
                context, "peer-instrumented", "action_abcdefghijk", fingerprint
            ))
        } finally {
            val edit = prefs.edit()
            if (oldV1 == null) edit.remove("claims_v1") else edit.putString("claims_v1", oldV1)
            if (oldV2 == null) edit.remove("claims_v2") else edit.putString("claims_v2", oldV2)
            edit.commit()
        }
    }
}
