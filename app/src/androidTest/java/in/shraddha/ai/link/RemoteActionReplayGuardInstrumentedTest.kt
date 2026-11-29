package `in`.shraddha.ai.link

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteActionReplayGuardInstrumentedTest {
    @Test
    fun replayClaimSurvivesNewGuardInstanceAndProcessStyleRecreation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v1", null)
        try {
            prefs.edit().putString("claims_v1", "[]").commit()
            val first = RemoteActionReplayGuard()
            assertTrue(first.claimPersisted(context, "peer-instrumented", "action_1234567890"))
            // A newly constructed guard models process recreation; persisted claim still blocks replay.
            val afterRestart = RemoteActionReplayGuard()
            assertFalse(afterRestart.claimPersisted(context, "peer-instrumented", "action_1234567890"))
            assertTrue(afterRestart.claimPersisted(context, "other-peer", "action_1234567890"))
        } finally {
            if (old == null) prefs.edit().remove("claims_v1").commit()
            else prefs.edit().putString("claims_v1", old).commit()
        }
    }

    @Test
    fun corruptReplayStoreFailsClosed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v1", null)
        try {
            prefs.edit().putString("claims_v1", "{broken").commit()
            assertFalse(RemoteActionReplayGuard().claimPersisted(
                context, "peer-instrumented", "action_abcdefghijk"
            ))
        } finally {
            if (old == null) prefs.edit().remove("claims_v1").commit()
            else prefs.edit().putString("claims_v1", old).commit()
        }
    }
}
