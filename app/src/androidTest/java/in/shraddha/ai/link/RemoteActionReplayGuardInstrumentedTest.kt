package `in`.shraddha.ai.link

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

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
    fun concurrentGuardInstancesCannotClaimTheSameDurableAction() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v1", null)
        try {
            prefs.edit().putString("claims_v1", "[]").commit()
            val ready = CountDownLatch(2)
            val start = CountDownLatch(1)
            val accepted = AtomicInteger(0)
            val guards = listOf(RemoteActionReplayGuard(), RemoteActionReplayGuard())
            val workers = guards.map { guard ->
                Thread {
                    ready.countDown()
                    start.await()
                    if (guard.claimPersisted(context, "peer-race", "action_concurrent_1234")) {
                        accepted.incrementAndGet()
                    }
                }.apply { start() }
            }
            assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS))
            start.countDown()
            workers.forEach { it.join(5_000) }
            assertTrue(workers.none { it.isAlive })
            assertTrue("Exactly one guard may claim a given peer/action pair", accepted.get() == 1)
        } finally {
            if (old == null) prefs.edit().remove("claims_v1").commit()
            else prefs.edit().putString("claims_v1", old).commit()
        }
    }

    @Test
    fun persistedReplayStoreFailsClosedWhenWallClockMovesBackwards() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v1", null)
        try {
            val future = System.currentTimeMillis() + 60_000L
            val seeded = """[{"peer":"peer-clock","action":"action_clock_12345","at":$future}]"""
            prefs.edit().putString("claims_v1", seeded).commit()
            assertFalse(RemoteActionReplayGuard().claimPersisted(
                context, "peer-clock", "action_new_clock_1234"
            ))
        } finally {
            if (old == null) prefs.edit().remove("claims_v1").commit()
            else prefs.edit().putString("claims_v1", old).commit()
        }
    }

    @Test
    fun persistedReplayStoreFailsClosedAtCapacity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_remote_action_replay", Context.MODE_PRIVATE)
        val old = prefs.getString("claims_v1", null)
        try {
            val now = System.currentTimeMillis()
            val seeded = """[{"peer":"peer-full","action":"action_existing_1234","at":$now}]"""
            prefs.edit().putString("claims_v1", seeded).commit()
            assertFalse(RemoteActionReplayGuard(maxEntries = 1).claimPersisted(
                context, "peer-new", "action_new_claim_12345"
            ))
            assertFalse(RemoteActionReplayGuard(maxEntries = 1).claimPersisted(
                context, "peer-full", "action_existing_1234"
            ))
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
