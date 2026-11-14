package replica;

import common.*;

import java.rmi.server.UnicastRemoteObject;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A single replica of the auction service.
 *
 * Every replica keeps the full auction state machine in memory plus a replicated
 * log of the operations that produced it. One replica acts as the sequencer
 * (leader): it assigns each operation a sequence number and drives a two-phase
 * propose/commit protocol so that all replicas apply the same operations in the
 * same order.
 *
 *   - handleClientOperation: leader-only entry point for state-mutating calls.
 *   - propose / commitUpTo:  the replication protocol the leader runs on followers.
 *   - getEntriesAfter:       lets a lagging or recovering replica catch up.
 *
 * Read-only calls (getSpec, listItems) are served straight from local state.
 */
public class ReplicaImpl extends UnicastRemoteObject implements ReplicatedAuction {

    // ----- sequencing & log state -----
    private boolean isLeader = false;
    private long lastSeqAssigned = 0;   // highest sequence number this leader has handed out
    private long lastCommitted = 0;     // highest sequence number committed locally
    private long lastApplied = 0;       // highest sequence number applied to the state machine
    private TreeMap<Long, LogEntry> log = new TreeMap<>();

    // ----- in-memory state machine (ConcurrentHashMap so reads stay safe alongside the apply path) -----
    private final Map<Integer, String> registeredUsers = new ConcurrentHashMap<>();
    private final Map<Integer, AuctionItem> activeItems = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> itemOwners = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> highestBidders = new ConcurrentHashMap<>();

    private final AtomicInteger userIDCounter = new AtomicInteger(0);
    private final AtomicInteger itemIDCounter = new AtomicInteger(0);

    // ----- identity -----
    private final int id;
    private final String myName;

    public ReplicaImpl(int id, String rmiName) throws RemoteException {
        this.id = id;
        this.myName = rmiName;
    }

    // ================= Read-only auction queries (served from local state) =================

    @Override
    public AuctionItem getSpec(int itemID) {
        return activeItems.get(itemID);
    }

    @Override
    public AuctionItem[] listItems() {
        return activeItems.values().toArray(new AuctionItem[0]);
    }

    // ================= Local state-machine mutations (only ever called via apply) =================

    private int newAuction(int userID, AuctionSaleItem item) {
        if (!registeredUsers.containsKey(userID)) {
            return -1;
        }

        int newItemID = itemIDCounter.incrementAndGet();
        AuctionItem auctionItem = new AuctionItem(newItemID, item.name, item.description, item.reservePrice);

        activeItems.put(newItemID, auctionItem);
        itemOwners.put(newItemID, userID);
        return newItemID;
    }

    private AuctionResult closeAuction(int userID, int itemID) {
        if (!activeItems.containsKey(itemID)) {
            return null;
        }

        // Only the creator may close the auction.
        Integer owner = itemOwners.get(itemID);
        if (owner == null || owner != userID) {
            return null;
        }

        AuctionItem item = activeItems.remove(itemID);
        itemOwners.remove(itemID);

        // Winner defaults to 0 when nobody bid.
        Integer winnerID = highestBidders.remove(itemID);
        int finalWinner = (winnerID == null) ? 0 : winnerID;

        return new AuctionResult(itemID, finalWinner, item.highestBid);
    }

    private boolean bid(int userID, int itemID, int price) {
        if (!registeredUsers.containsKey(userID)) {
            return false;
        }

        AuctionItem item = activeItems.get(itemID);
        if (item == null) {
            return false;
        }

        // Lock the item so two concurrent bids can't both read the same high bid.
        synchronized (item) {
            if (price > item.highestBid && price >= item.reservePrice) {
                item.highestBid = price;
                highestBidders.put(itemID, userID);
                return true;
            }
        }

        return false;
    }

    private int register(String email) {
        int uid = userIDCounter.incrementAndGet();
        registeredUsers.put(uid, email);
        return uid;
    }

    // ================= Replication core =================

    @Override
    public synchronized OperationResult handleClientOperation(Operation op, List<String> memberList) throws RemoteException {
        if (!isLeader) {
            // The front-end should only ever route mutations to the current leader.
            return OperationResult.fail("Not leader");
        }

        // Assign the next sequence number and record the operation in our own log.
        long seqNo = ++lastSeqAssigned;
        log.put(seqNo, new LogEntry(seqNo, op));

        // Propose to every other member, counting acknowledgements (we ack ourselves).
        // Unreachable replicas are simply skipped.
        int acks = 1;
        int required = majority(memberList.size());

        for (String member : memberList) {
            if (member.equals(myName)) continue;
            try {
                ReplicatedAuction stub = lookup(member);
                stub.propose(seqNo, op);
                acks++;
            } catch (Exception e) {
                // Replica is down or unreachable - ignore it.
            }
        }

        // With a majority on board, commit locally and tell the followers to commit too.
        if (acks >= required) {
            LogEntry entry = log.get(seqNo);
            entry.committed = true;
            lastCommitted = seqNo;

            OperationResult result = apply(op);
            lastApplied = seqNo;

            for (String member : memberList) {
                if (member.equals(myName)) continue;
                try {
                    ReplicatedAuction stub = lookup(member);
                    stub.commitUpTo(seqNo);
                } catch (Exception e) {
                    // Ignore unreachable replicas; they'll catch up via getEntriesAfter.
                }
            }
            return result;
        }

        // Couldn't reach a majority - the operation is not durable, so reject it and give
        // its sequence number back. Leaving the uncommitted entry in place would burn the
        // slot: the next operation would commit at seqNo + 1 and every follower would stall
        // at the gap. Followers that did see this proposal overwrite it on the next propose.
        log.remove(seqNo);
        lastSeqAssigned = seqNo - 1;
        return OperationResult.fail("Quorum not reached");
    }

    /** Number of members needed for a majority quorum. */
    private int majority(int n) {
        return (n / 2) + 1;
    }

    @Override
    public synchronized boolean propose(long seqNo, Operation op) {
        // Record the proposed entry unless we've already committed something at this slot.
        LogEntry existing = log.get(seqNo);
        if (existing == null || !existing.committed) {
            log.put(seqNo, new LogEntry(seqNo, op));
            if (seqNo > lastSeqAssigned) lastSeqAssigned = seqNo;
        }
        return true;
    }

    @Override
    public synchronized boolean commitUpTo(long seqNo) {
        try {
            long next = lastApplied + 1;

            // If we're missing entries between what we've applied and seqNo, pull them from the leader.
            if (next < seqNo && !log.containsKey(seqNo)) {
                String leader = findLeaderName();
                if (leader != null) {
                    try {
                        ReplicatedAuction stub = lookup(leader);
                        List<LogEntry> missing = stub.getEntriesAfter(lastApplied);
                        for (LogEntry e : missing) {
                            log.put(e.seqNo, e);
                        }
                    } catch (Exception ignored) {
                        // Leader unreachable - apply what we can and stop at the first gap.
                    }
                }
            }

            // Apply committed entries in order, stopping at the first gap.
            while (next <= seqNo) {
                LogEntry e = log.get(next);
                if (e != null) {
                    e.committed = true;
                    apply(e.op);
                    lastApplied = next;
                    lastCommitted = next;
                    next++;
                } else {
                    break;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }

        return true;
    }

    /** Applies one operation to the local state machine and returns its result. */
    private OperationResult apply(Operation op) {
        switch (op.type) {
            case REGISTER -> {
                int uid = register(op.email);
                return OperationResult.reg(uid);
            }
            case NEW_AUCTION -> {
                int iid = newAuction(op.userId, new AuctionSaleItem(op.name, op.description, op.reservePrice));
                return (iid > 0) ? OperationResult.newA(iid) : OperationResult.fail("unknown user");
            }
            case BID -> {
                boolean ok = bid(op.userId, op.itemId, op.price);
                return OperationResult.bid(ok);
            }
            case CLOSE -> {
                AuctionResult ar = closeAuction(op.userId, op.itemId);
                if (ar == null) {
                    return OperationResult.fail("Auction close not permitted!");
                }
                return OperationResult.close(ar.itemID, ar.winningUser, ar.price);
            }
            default -> {
                return OperationResult.fail("Unknown op");
            }
        }
    }

    // ================= Sync & helpers =================

    @Override
    public List<LogEntry> getEntriesAfter(long fromSeq) {
        List<LogEntry> out = new ArrayList<>();
        synchronized (this) {
            for (var e : log.tailMap(fromSeq + 1).entrySet()) {
                LogEntry le = e.getValue();
                if (le.committed) {
                    out.add(new LogEntry(le.seqNo, le.op));
                }
            }
        }
        return out;
    }

    private String findLeaderName() throws Exception {
        Registry reg = LocateRegistry.getRegistry();
        frontend.FrontEndAdmin fe = (frontend.FrontEndAdmin) reg.lookup("FrontEnd");
        return fe.getCurrentSequencerName();
    }

    private ReplicatedAuction lookup(String rmiName) throws Exception {
        Registry reg = LocateRegistry.getRegistry();
        return (ReplicatedAuction) reg.lookup(rmiName);
    }

    @Override
    public long getLastCommittedSeqNo() {
        return lastCommitted;
    }

    @Override
    public boolean isSequencer() {
        return isLeader;
    }

    @Override
    public void setSequencer(boolean isLeader) {
        this.isLeader = isLeader;
        if (isLeader) {
            // A new leader must not reuse sequence numbers below what it has already committed.
            synchronized (this) {
                this.lastSeqAssigned = Math.max(this.lastSeqAssigned, this.lastCommitted);
            }
        }
    }
}
