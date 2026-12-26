import threading
import unittest

from pc_companion.remote_action_cancellation import RemoteActionCancellationRegistry


class RemoteActionCancellationRegistryTests(unittest.TestCase):
    from pc_companion.remote_action_cancellation import RemoteActionCancellationRegistry
    def test_cancel_before_action_arrival_creates_tombstone():
        registry = RemoteActionCancellationRegistry()
        assert registry.cancel("peer_123", "action_12345678")
        assert not registry.register("peer_123", "action_12345678")
        assert registry.is_cancelled("peer_123", "action_12345678")
    def test_dispatch_boundary_is_atomic_with_cancel():
        registry = RemoteActionCancellationRegistry()
        assert registry.register("peer_123", "action_12345678")
        assert registry.mark_dispatched("peer_123", "action_12345678")
        assert not registry.cancel("peer_123", "action_12345678")
        assert not registry.is_cancelled("peer_123", "action_12345678")
    def test_cancel_before_dispatch_prevents_dispatch():
        registry = RemoteActionCancellationRegistry()
        assert registry.register("peer_123", "action_12345678")
        assert registry.cancel("peer_123", "action_12345678")
        assert not registry.mark_dispatched("peer_123", "action_12345678")
    def test_peer_and_action_ids_are_scoped_and_validated():
        registry = RemoteActionCancellationRegistry()
        assert registry.register("peer_123", "action_12345678")
        assert not registry.is_cancelled("other_123", "action_12345678")
        assert not registry.cancel("../bad", "action_12345678")
        assert not registry.register("peer_123", "../bad")
    def test_registry_is_bounded_and_expiring_without_evicting_cancel_tombstones():
        now = [10.0]
        registry = RemoteActionCancellationRegistry(max_entries=2, ttl_seconds=2, clock=lambda: now[0])
        assert registry.cancel("peer_123", "action_12345678")
        assert registry.register("peer_123", "action_22345678")
        # Capacity pressure must reject new state rather than evict an earlier cancel.
        assert not registry.cancel("peer_123", "action_32345678")
        assert not registry.register("peer_123", "action_42345678")
        assert registry.is_cancelled("peer_123", "action_12345678")
        assert len(registry) == 2
        now[0] = 13.0
        assert len(registry) == 0
    def test_concurrent_cancel_and_dispatch_has_one_winner():
        registry = RemoteActionCancellationRegistry()
        assert registry.register("peer_123", "action_12345678")
        barrier = threading.Barrier(3)
        outcomes = {}
        def cancel():
            barrier.wait()
            outcomes["cancel"] = registry.cancel("peer_123", "action_12345678")
        def dispatch():
            barrier.wait()
            outcomes["dispatch"] = registry.mark_dispatched("peer_123", "action_12345678")
        threads = [threading.Thread(target=cancel), threading.Thread(target=dispatch)]
        for thread in threads:
            thread.start()
        barrier.wait()
        for thread in threads:
            thread.join()
        assert outcomes["cancel"] != outcomes["dispatch"]
