package io.qzz.centralmacatuba.mcraft.voicechat.service;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * In-memory executable model of the backend contract; this does not test a production backend implementation.
 * The deployed backend must independently test atomic revision CAS, idempotency, and LiveKit side-effect fencing.
 */
class ModerationRevisionContractTest {
    @Test
    void lateOlderMutationCannotOverwriteNewerAcceptedRevisionWithinScope() {
        ContractStore store = new ContractStore();
        Scope scope = new Scope("server-a", "room-a", UUID.randomUUID());
        UUID newerOperation = UUID.randomUUID();

        store.apply(scope, 22L, newerOperation, false);

        assertThrows(StaleRevisionException.class,
                () -> store.apply(scope, 21L, UUID.randomUUID(), true));
        assertEquals(new State(22L, newerOperation, false), store.state(scope));
    }

    @Test
    void samePlayerHasIndependentRevisionSequencesAcrossRooms() {
        ContractStore store = new ContractStore();
        UUID player = UUID.randomUUID();
        Scope roomA = new Scope("server-a", "room-a", player);
        Scope roomB = new Scope("server-a", "room-b", player);

        State roomAState = store.apply(roomA, 22L, UUID.randomUUID(), true);
        State roomBState = store.apply(roomB, 1L, UUID.randomUUID(), false);

        assertEquals(new State(22L, roomAState.operationId(), true), store.state(roomA));
        assertEquals(new State(1L, roomBState.operationId(), false), store.state(roomB));
    }

    @Test
    void samePlayerHasIndependentStateAcrossServers() {
        ContractStore store = new ContractStore();
        UUID player = UUID.randomUUID();
        Scope serverA = new Scope("server-a", "room", player);
        Scope serverB = new Scope("server-b", "room", player);

        store.apply(serverA, 8L, UUID.randomUUID(), true);
        store.apply(serverB, 1L, UUID.randomUUID(), false);

        assertTrue(store.state(serverA).muted());
        assertFalse(store.state(serverB).muted());
    }

    @Test
    void retryingIdenticalOperationIsIdempotent() {
        ContractStore store = new ContractStore();
        Scope scope = new Scope("server-a", "room-a", UUID.randomUUID());
        UUID operation = UUID.randomUUID();

        State first = store.apply(scope, 7L, operation, true);
        State retry = store.apply(scope, 7L, operation, true);

        assertSame(first, retry);
        assertEquals(1, store.acceptedMutationCount());
    }

    @Test
    void replayOfSupersededOperationReturnsLatestAcceptedState() {
        ContractStore store = new ContractStore();
        Scope scope = new Scope("server-a", "room-a", UUID.randomUUID());
        UUID olderOperation = UUID.randomUUID();
        UUID newerOperation = UUID.randomUUID();

        State older = store.apply(scope, 7L, olderOperation, true);
        State newer = store.apply(scope, 8L, newerOperation, false);
        State replay = store.apply(scope, 7L, olderOperation, true);

        assertEquals(8L, replay.revision());
        assertEquals(newerOperation, replay.operationId());
        assertFalse(replay.muted());
        assertEquals(newer, replay);
        assertEquals(2, store.acceptedMutationCount());
        assertEquals(7L, older.revision());
    }

    @Test
    void operationIdCannotBeReusedWithDifferentPayloadOrScope() {
        ContractStore store = new ContractStore();
        UUID player = UUID.randomUUID();
        UUID operation = UUID.randomUUID();
        Scope originalScope = new Scope("server-a", "room-a", player);
        store.apply(originalScope, 7L, operation, true);

        assertThrows(IllegalArgumentException.class,
                () -> store.apply(originalScope, 7L, operation, false));
        assertThrows(IllegalArgumentException.class,
                () -> store.apply(new Scope("server-a", "room-b", player), 7L, operation, true));
    }

    private record Scope(String serverId, String room, UUID playerId) { }
    private record State(long revision, UUID operationId, boolean muted) { }
    private record StoredOperation(Scope scope, State state) { }

    private static final class ContractStore {
        private final Map<Scope, State> states = new HashMap<>();
        private final Map<UUID, StoredOperation> operations = new HashMap<>();
        private int acceptedMutationCount;

        synchronized State apply(Scope scope, long revision, UUID operationId, boolean muted) {
            StoredOperation previousOperation = operations.get(operationId);
            if (previousOperation != null) {
                State previousState = previousOperation.state();
                if (previousOperation.scope().equals(scope) && previousState.revision() == revision
                        && previousState.muted() == muted) {
                    State latest = states.get(scope);
                    // A replay must never claim that a superseded mutation is still effective.
                    // The backend must reconcile this latest state in LiveKit before returning 2xx.
                    if (latest == null) throw new IllegalStateException("Accepted operation has no current state.");
                    return latest;
                }
                throw new IllegalArgumentException("Idempotency key reused with a different payload.");
            }

            State current = states.getOrDefault(scope, new State(0L, new UUID(0L, 0L), false));
            if (revision <= current.revision()) throw new StaleRevisionException();

            State accepted = new State(revision, operationId, muted);
            states.put(scope, accepted);
            operations.put(operationId, new StoredOperation(scope, accepted));
            acceptedMutationCount++;
            return accepted;
        }

        State state(Scope scope) {
            return states.get(scope);
        }

        int acceptedMutationCount() {
            return acceptedMutationCount;
        }
    }

    private static final class StaleRevisionException extends RuntimeException { }
}
