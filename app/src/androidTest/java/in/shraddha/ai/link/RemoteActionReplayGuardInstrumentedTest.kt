package `in`.shraddha.ai.link

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class RemoteActionReplayGuardInstrumentedTest {
    private val fingerprint = "A1B2-C3D4-E5F6-0718-192A-3B4C-5D6E-7F80"

    @Test
    fun replayClaimSurvivesNewGuardInstanceAndProcessStyleRecreation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v2", null)
        try {
            prefs.edit().putString("claims_v2", "[]").commit()
            val first = RemoteActionReplayGuard()
            assertTrue(first.claimPersisted(context, "peer-instrumented", "action_1234567890", fingerprint))
            val afterRestart = RemoteActionReplayGuard()
            assertFalse(afterRestart.claimPersisted(context, "peer-instrumented", "action_1234567890", fingerprint))
            assertTrue(afterRestart.claimPersisted(context, "other-peer", "action_1234567890", fingerprint))
        } finally {
            if (old == null) prefs.edit().remove("claims_v2").commit()
            else prefs.edit().putString("claims_v2", old).commit()
        }
    }

    @Test
    fun sameKeyEpochRejectsReplayRegardlessOfElapsedTime() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v2", null)
        try {
            prefs.edit().putString("claims_v2", "[]").commit()
            val guard = RemoteActionReplayGuard()
            assertTrue(guard.claimPersisted(context, "peer-long-session", "action_long_lived_123", fingerprint))
            // Durable claims have no ten-minute expiry while the verified key is unchanged.
            assertFalse(guard.claimPersisted(context, "peer-long-session", "action_long_lived_123", fingerprint))
        } finally {
            if (old == null) prefs.edit().remove("claims_v2").commit()
            else prefs.edit().putString("claims_v2", old).commit()
        }
    }

    @Test
    fun aNewVerifiedFingerprintStartsANewReplayEpoch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v2", null)
        val nextFingerprint = "B1B2-C3D4-E5F6-0718-192A-3B4C-5D6E-7F81"
        try {
            prefs.edit().putString("claims_v2", "[]").commit()
            val guard = RemoteActionReplayGuard()
            assertTrue(guard.claimPersisted(context, "peer-rotated", "action_rekeyed_1234", fingerprint))
            assertTrue(guard.claimPersisted(context, "peer-rotated", "action_rekeyed_1234", nextFingerprint))
            assertFalse(guard.claimPersisted(context, "peer-rotated", "action_rekeyed_1234", nextFingerprint))
        } finally {
            if (old == null) prefs.edit().remove("claims_v2").commit()
            else prefs.edit().putString("claims_v2", old).commit()
        }
    }

    @Test
    fun concurrentGuardInstancesCannotClaimTheSameDurableAction() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v2", null)
        try {
            prefs.edit().putString("claims_v2", "[]").commit()
            val ready = CountDownLatch(2)
            val start = CountDownLatch(1)
            val accepted = AtomicInteger(0)
            val guards = listOf(RemoteActionReplayGuard(), RemoteActionReplayGuard())
            val workers = guards.map { guard ->
                Thread {
                    ready.countDown()
                    start.await()
                    if (guard.claimPersisted(context, "peer-race", "action_concurrent_1234", fingerprint)) {
                        accepted.incrementAndGet()
                    }
                }.apply { start() }
            }
            assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS))
            start.countDown()
            workers.forEach { it.join(5_000) }
            assertTrue(workers.none { it.isAlive })
            assertTrue("Exactly one guard may claim a given peer/action/key tuple", accepted.get() == 1)
        } finally {
            if (old == null) prefs.edit().remove("claims_v2").commit()
            else prefs.edit().putString("claims_v2", old).commit()
        }
    }

    @Test
    fun persistedReplayStoreFailsClosedAtCapacity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v2", null)
        try {
            val seeded = """[{"peer":"peer-full","fingerprint":"$fingerprint","action":"action_existing_1234"}]"""
            prefs.edit().putString("claims_v2", seeded).commit()
            val guard = RemoteActionReplayGuard(maxEntries = 1)
            assertFalse(guard.claimPersisted(context, "peer-full", "action_existing_1234", fingerprint))
            assertFalse(guard.claimPersisted(context, "peer-new", "action_new_claim_12345", fingerprint))
        } finally {
            if (old == null) prefs.edit().remove("claims_v2").commit()
            else prefs.edit().putString("claims_v2", old).commit()
        }
    }

    @Test
    fun corruptReplayStoreFailsClosed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v2", null)
        try {
            prefs.edit().putString("claims_v2", "{broken").commit()
            assertFalse(RemoteActionReplayGuard().claimPersisted(
                context, "peer-instrumented", "action_abcdefghijk", fingerprint
            ))
        } finally {
            if (old == null) prefs.edit().remove("claims_v2").commit()
            else prefs.edit().putString("claims_v2", old).commit()
        }
    }

    @Test
    fun invalidFingerprintCannotClaimAnAction() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v2", null)
        try {
            prefs.edit().putString("claims_v2", "[]").commit()
            assertFalse(RemoteActionReplayGuard().claimPersisted(
                context, "peer-invalid", "action_invalid_1234", "not-a-fingerprint"
            ))
        } finally {
            if (old == null) prefs.edit().remove("claims_v2").commit()
            else prefs.edit().putString("claims_v2", old).commit()
        }
    }
}
