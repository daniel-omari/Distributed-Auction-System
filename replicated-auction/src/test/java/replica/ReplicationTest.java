package replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import common.LogEntry;
import common.Operation;
import common.OperationResult;

import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Runs real replicas in one JVM against a local RMI registry. A replica is "down" when its
 * name is not bound: the leader's lookup fails exactly as it does when the process is gone.
 */
@Timeout(20)
class ReplicationTest {

    private static int nextId = 0;

    private final List<String> members = new ArrayList<>();
    private final List<ReplicaImpl> cluster = new ArrayList<>();
    private final Set<Integer> running = new HashSet<>();
    private ReplicaImpl r1, r2, r3;

    @BeforeEach
    void startThreeReplicas() throws Exception {
        for (int i = 0; i < 3; i++) {
            String name = "test-replica-" + (++nextId);
            members.add(name);
            cluster.add(new ReplicaImpl(name));
            up(i);
        }
        r1 = cluster.get(0); r2 = cluster.get(1); r3 = cluster.get(2);
        for (ReplicaImpl r : cluster) assertTrue(r.requestVote(1, true).granted());
        assertTrue(r1.lead(1, members));
    }

    @AfterEach
    void stopReplicas() throws Exception {
        for (int i = 0; i < 3; i++) {
            if (running.contains(i)) down(i);
            UnicastRemoteObject.unexportObject(cluster.get(i), true);
        }
    }

    private void up(int i) throws Exception {
        TestRegistry.bind(members.get(i), cluster.get(i));
        running.add(i);
    }

    private void down(int i) throws Exception {
        TestRegistry.unbind(members.get(i));
        running.remove(i);
    }

    private OperationResult run(ReplicaImpl leader, Operation op) throws Exception {
        return leader.handleClientOperation(op, members);
    }

    /** Every replica has applied the same operations and holds the same items and bids. */
    private void assertIdentical(ReplicaImpl... replicas) throws Exception {
        for (ReplicaImpl r : replicas) {
            assertEquals(stateOf(replicas[0]), stateOf(r));
        }
    }

    private static String stateOf(ReplicaImpl r) throws Exception {
        StringBuilder s = new StringBuilder("seq " + r.getLastCommittedSeqNo());
        for (AuctionItem i : r.listItems()) s.append("; ").append(i.itemID).append(i.name).append(i.highestBid);
        return s.toString();
    }

    @Test
    void committedOperationsReachEveryReplica() throws Exception {
        int seller = run(r1, Operation.register("a@example.com")).userId;
        int bidder = run(r1, Operation.register("b@example.com")).userId;
        int item = run(r1, Operation.newAuction(seller, "Lamp", "Brass", 10)).itemId;
        assertTrue(run(r1, Operation.bid(bidder, item, 25)).bidOk);

        assertEquals(25, r3.getSpec(item).highestBid);
        assertIdentical(r1, r2, r3);
    }

    @Test
    void aFollowerDoesNotAcceptClientOperations() throws Exception {
        OperationResult result = run(r2, Operation.register("a@example.com"));
        assertFalse(result.ok);
        assertEquals("Not leader", result.error);
    }

    @Test
    void theClusterKeepsWorkingWithOneReplicaDown() throws Exception {
        down(2);
        assertTrue(run(r1, Operation.register("a@example.com")).ok);
        assertIdentical(r1, r2);
    }

    @Test
    void aRefusedWriteIsNeverApplied() throws Exception {
        // Both followers are away, so the leader alone is not a majority.
        down(1); down(2);
        OperationResult refused = run(r1, Operation.register("ghost@example.com"));
        assertFalse(refused.ok);
        assertEquals("Quorum not reached", refused.error);

        // They come back. The next write commits everywhere, and the refused one has left no trace.
        up(1); up(2);
        assertEquals(1, run(r1, Operation.register("a@example.com")).userId);
        assertIdentical(r1, r2, r3);
    }

    @Test
    void aFollowerThatMissedOperationsCatchesUp() throws Exception {
        down(2);
        int seller = run(r1, Operation.register("a@example.com")).userId;
        run(r1, Operation.newAuction(seller, "Lamp", "Brass", 10));
        up(2);
        run(r1, Operation.newAuction(seller, "Chair", "Oak", 10));

        assertEquals(2, r3.listItems().length);
        assertIdentical(r1, r2, r3);
    }

    @Test
    void anEntryTheOldLeaderLeftBehindIsSettledTheSameWayEverywhere() throws Exception {
        // The leader gets one entry to replica 2 and crashes before telling anyone it's committed.
        Operation op = Operation.register("halfway@example.com");
        long seq = r2.getLastCommittedSeqNo();
        assertTrue(r2.append(1, seq, 1, List.of(new LogEntry(seq + 1, 1, op)), seq).ok());
        down(0);

        Vote v2 = r2.requestVote(2, false), v3 = r3.requestVote(2, false);
        assertTrue(v2.lastSeq() > v3.lastSeq());        // so the front-end picks replica 2
        assertTrue(r2.lead(2, members));

        // The client's retry gets the result of the entry, instead of a second registration.
        assertEquals(1, run(r2, op).userId);
        assertEquals(2, run(r2, Operation.register("next@example.com")).userId);
        assertIdentical(r2, r3);

        up(0);
        assertTrue(r2.sync(members));
        assertIdentical(r1, r2, r3);
    }

    @Test
    void aReplacedLeaderCannotCommitAndDropsItsLeftovers() throws Exception {
        r2.requestVote(2, false); r3.requestVote(2, false);     // replica 1 doesn't hear about it
        assertTrue(r3.lead(2, members.subList(1, 3)));

        OperationResult stale = run(r1, Operation.register("stale@example.com"));
        assertTrue(stale.retry);
        assertEquals(1, run(r3, Operation.register("a@example.com")).userId);
        assertIdentical(r1, r2, r3);
    }

    @Test
    void aRestartedReplicaCannotVoteUntilItHasTheLog() throws Exception {
        run(r1, Operation.register("a@example.com"));
        UnicastRemoteObject.unexportObject(r3, true);
        r3 = new ReplicaImpl(members.get(2));       // same name, empty memory
        cluster.set(2, r3);
        up(2);

        assertFalse(r3.requestVote(2, false).granted());
        assertTrue(r1.sync(members));
        assertTrue(r3.requestVote(2, false).granted());
        assertIdentical(r1, r3);
    }

    @Test
    void theSameOperationIsAppliedOnce() throws Exception {
        Operation op = Operation.register("a@example.com");
        assertEquals(1, run(r1, op).userId);
        assertEquals(1, run(r1, op).userId);
        assertEquals(2, run(r1, Operation.register("b@example.com")).userId);
    }
}
