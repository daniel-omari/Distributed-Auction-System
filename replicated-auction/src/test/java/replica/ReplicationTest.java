package replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import common.Operation;
import common.OperationResult;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Runs real replicas in one JVM against a local RMI registry. A replica is "down" when its
 * name is not bound: the leader's lookup fails exactly as it does when the process is gone.
 */
class ReplicationTest {

    private static Registry registry;
    private static int nextId = 0;

    private final List<String> bound = new ArrayList<>();
    private final List<ReplicaImpl> replicas = new ArrayList<>();

    @BeforeAll
    static void startRegistry() throws Exception {
        registry = LocateRegistry.createRegistry(Registry.REGISTRY_PORT);
    }

    @AfterEach
    void stopReplicas() throws Exception {
        for (String name : new ArrayList<>(bound)) down(name);
        for (ReplicaImpl r : replicas) UnicastRemoteObject.unexportObject(r, true);
    }

    /** Creates a replica with a name unique to this test. It starts "down" until up() binds it. */
    private ReplicaImpl replica(List<String> members) throws Exception {
        String name = "test-replica-" + (++nextId);
        ReplicaImpl r = new ReplicaImpl(nextId, name);
        replicas.add(r);
        members.add(name);
        return r;
    }

    private void up(String name, ReplicaImpl r) throws Exception {
        registry.rebind(name, r);
        bound.add(name);
    }

    private void down(String name) throws Exception {
        registry.unbind(name);
        bound.remove(name);
    }

    @Test
    void committedOperationsReachEveryReplica() throws Exception {
        List<String> members = new ArrayList<>();
        ReplicaImpl leader = replica(members), f1 = replica(members), f2 = replica(members);
        up(members.get(0), leader); up(members.get(1), f1); up(members.get(2), f2);
        leader.setSequencer(true);

        int seller = leader.handleClientOperation(Operation.register("a@example.com"), members).userId;
        int bidder = leader.handleClientOperation(Operation.register("b@example.com"), members).userId;
        int item = leader.handleClientOperation(Operation.newAuction(seller, "Lamp", "Brass", 10), members).itemId;
        assertTrue(leader.handleClientOperation(Operation.bid(bidder, item, 25), members).bidOk);

        for (ReplicaImpl r : List.of(leader, f1, f2)) {
            assertEquals(4, r.getLastCommittedSeqNo());
            assertEquals(25, r.getSpec(item).highestBid);
        }
    }

    @Test
    void aFollowerDoesNotAcceptClientOperations() throws Exception {
        List<String> members = new ArrayList<>();
        ReplicaImpl follower = replica(members);
        up(members.get(0), follower);

        OperationResult result = follower.handleClientOperation(Operation.register("a@example.com"), members);
        assertFalse(result.ok);
        assertEquals("Not leader", result.error);
    }

    @Test
    void theClusterKeepsWorkingWithOneReplicaDown() throws Exception {
        List<String> members = new ArrayList<>();
        ReplicaImpl leader = replica(members), f1 = replica(members);
        replica(members);                                   // the third replica never comes up
        up(members.get(0), leader); up(members.get(1), f1);
        leader.setSequencer(true);

        assertTrue(leader.handleClientOperation(Operation.register("a@example.com"), members).ok);
        assertEquals(1, f1.getLastCommittedSeqNo());
    }

    @Test
    void aFailedQuorumDoesNotStallTheFollowers() throws Exception {
        List<String> members = new ArrayList<>();
        ReplicaImpl leader = replica(members), f1 = replica(members), f2 = replica(members);
        up(members.get(0), leader); up(members.get(1), f1); up(members.get(2), f2);
        leader.setSequencer(true);
        assertTrue(leader.handleClientOperation(Operation.register("a@example.com"), members).ok);

        // Both followers go away: the leader alone is not a majority, so the write is refused.
        down(members.get(1)); down(members.get(2));
        OperationResult refused = leader.handleClientOperation(Operation.register("lost@example.com"), members);
        assertFalse(refused.ok);
        assertEquals("Quorum not reached", refused.error);

        // They come back. The next write must commit everywhere, with no gap left behind
        // by the refused one.
        up(members.get(1), f1); up(members.get(2), f2);
        OperationResult ok = leader.handleClientOperation(Operation.register("b@example.com"), members);
        assertTrue(ok.ok);
        assertEquals(2, ok.userId);
        for (ReplicaImpl r : List.of(leader, f1, f2)) {
            assertEquals(2, r.getLastCommittedSeqNo());
        }
    }

    @Test
    void aRefusedOperationIsNeverAppliedByTheFollowerThatSawIt() throws Exception {
        // Five members, but only the leader and one follower are up: 2 of 5 is not a majority.
        List<String> members = new ArrayList<>();
        ReplicaImpl leader = replica(members), f1 = replica(members), f2 = replica(members);
        replica(members); replica(members);
        up(members.get(0), leader); up(members.get(1), f1);
        leader.setSequencer(true);

        // f1 receives this proposal, but it is refused for lack of a quorum.
        assertFalse(leader.handleClientOperation(Operation.register("ghost@example.com"), members).ok);

        // A third replica arrives, so writes succeed again.
        up(members.get(2), f2);
        int seller = leader.handleClientOperation(Operation.register("a@example.com"), members).userId;
        int item = leader.handleClientOperation(Operation.newAuction(seller, "Lamp", "Brass", 10), members).itemId;

        // f1 must hold exactly the leader's state: the ghost registration was overwritten,
        // not applied, so the same user owns the same item on both.
        assertEquals(1, seller);
        assertEquals(leader.getLastCommittedSeqNo(), f1.getLastCommittedSeqNo());
        assertEquals(1, f1.listItems().length);
        assertEquals("Lamp", f1.getSpec(item).name);
        assertEquals(leader.getLastCommittedSeqNo(), f2.getLastCommittedSeqNo());
    }
}
