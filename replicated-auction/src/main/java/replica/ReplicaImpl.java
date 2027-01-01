package replica;

import common.*;

import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A single replica of the auction service.
 *
 * Every replica keeps the full auction state in memory, plus the log of operations that
 * produced it. One replica leads: it gives each operation the next sequence number and
 * replicates its log to the others, which apply the same operations in the same order.
 *
 * The protocol follows Raft, except that the front-end runs the elections:
 *
 *   - Every leader has a term, higher than any before it. Replicas refuse a leader from an
 *     older term, so one that was replaced can't commit anything more.
 *   - Entries are only added after the entry they followed at the leader. A replica that
 *     missed something refuses, and the leader resends from its last committed entry.
 *   - An operation is committed once a majority has it. An election also needs a majority
 *     and picks the most complete log, so the winner always has every committed operation.
 */
public class ReplicaImpl extends UnicastRemoteObject implements ReplicatedAuction {

    // ----- replication state, guarded by `this`, which is never held during a remote call -----
    private final List<LogEntry> log = new ArrayList<>();   // sequence number n is at index n - 1
    private long term = 0;
    private long lastCommitted = 0;
    private boolean leading = false;
    private boolean joining = true;                         // no log from a leader yet, so no vote
    private final Map<UUID, OperationResult> results = new HashMap<>();

    // ----- leader only -----
    private final Object leaderLock = new Object();         // one client operation at a time
    private final Map<String, Long> replicated = new HashMap<>();   // how far each member's log is known to match

    // ----- in-memory state machine (ConcurrentHashMap so reads stay safe alongside the apply path) -----
    private final Map<Integer, String> registeredUsers = new ConcurrentHashMap<>();
    private final Map<Integer, AuctionItem> activeItems = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> itemOwners = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> highestBidders = new ConcurrentHashMap<>();

    private final AtomicInteger userIDCounter = new AtomicInteger(0);
    private final AtomicInteger itemIDCounter = new AtomicInteger(0);

    // ----- identity -----
    private final String myName;

    public ReplicaImpl(String rmiName) throws RemoteException {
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

    // ================= Local state-machine mutations (only ever called via execute) =================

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

    // ================= Leader =================

    @Override
    public OperationResult handleClientOperation(Operation op, List<String> members) throws RemoteException {
        synchronized (leaderLock) {
            long myTerm;
            synchronized (this) {
                if (!leading) return OperationResult.retry("Not leader");
                OperationResult earlier = results.get(op.id);
                if (earlier != null) return earlier;        // a retry of something already done
                myTerm = term;
            }

            // Ask first. Without a majority the operation is refused before it enters any log.
            if (!replicate(myTerm, members)) return OperationResult.retry("Quorum not reached");

            synchronized (this) {
                if (!leading || term != myTerm) return OperationResult.retry("Not leader");
                // A retry may already be in the log, waiting for its majority.
                if (log.stream().skip(lastCommitted).noneMatch(e -> e.op().id.equals(op.id))) {
                    log.add(new LogEntry(log.size() + 1, myTerm, op));
                }
            }
            if (!replicate(myTerm, members)) {
                // The majority disappeared in between. The entry stays, and either commits with
                // the next operation or is settled by the next leader.
                return OperationResult.retry("Quorum lost while replicating");
            }
            replicate(myTerm, members);     // tells the followers it's committed

            synchronized (this) {
                OperationResult result = results.get(op.id);
                return result != null ? result : OperationResult.retry("Not leader");
            }
        }
    }

    @Override
    public boolean sync(List<String> members) throws RemoteException {
        synchronized (leaderLock) {
            long myTerm;
            synchronized (this) {
                if (!leading) return false;
                myTerm = term;
            }
            return replicate(myTerm, members);
        }
    }

    /**
     * Brings every member's log in line with ours, then commits whatever a majority has.
     * Returns whether that is everything. Members that can't be reached are skipped.
     */
    private boolean replicate(long myTerm, List<String> members) {
        long target;
        synchronized (this) {
            target = log.size();
        }
        int have = 1;   // ourselves
        for (String member : members) {
            if (!member.equals(myName) && bringUpToDate(member, myTerm)) have++;
        }
        synchronized (this) {
            if (!leading || term != myTerm || have < majority(members.size())) return false;
            // Only an entry of our own term counts as committed by itself. Earlier ones are
            // committed along with it (Raft, section 5.4.2).
            if (target > 0 && entry(target).term() == myTerm) commitUpTo(target);
            return true;
        }
    }

    private boolean bringUpToDate(String member, long myTerm) {
        long from = replicated.getOrDefault(member, 0L);
        try {
            ReplicatedAuction stub = lookup(member);
            for (int attempt = 0; attempt < 2; attempt++) {
                long prevTerm, commit;
                List<LogEntry> entries;
                synchronized (this) {
                    if (!leading || term != myTerm) return false;
                    from = Math.min(from, log.size());
                    prevTerm = from == 0 ? 0 : entry(from).term();
                    entries = new ArrayList<>(log.subList((int) from, log.size()));
                    commit = lastCommitted;
                }
                AppendResult reply = stub.append(myTerm, from, prevTerm, entries, commit);
                if (reply.ok()) {
                    replicated.put(member, from + entries.size());
                    return true;
                }
                if (reply.term() > myTerm) {
                    stepDown(reply.term());
                    return false;
                }
                from = reply.lastCommitted();   // what it has committed always matches our log
            }
        } catch (Exception e) {
            // Down or unreachable. It's brought up to date the next time it answers.
        }
        replicated.remove(member);
        return false;
    }

    /** Number of members needed for a majority. */
    public static int majority(int members) {
        return members / 2 + 1;
    }

    // ================= Follower =================

    @Override
    public synchronized AppendResult append(long leaderTerm, long prevSeq, long prevTerm,
                                            List<LogEntry> entries, long leaderCommit) {
        if (leaderTerm < term) return new AppendResult(false, term, lastCommitted);
        stepDown(leaderTerm);

        if (prevSeq > log.size() || (prevSeq > 0 && entry(prevSeq).term() != prevTerm)) {
            return new AppendResult(false, term, lastCommitted);
        }
        for (LogEntry e : entries) {
            if (e.seqNo() <= log.size()) {
                if (entry(e.seqNo()).term() == e.term()) continue;      // already have it
                log.subList((int) e.seqNo() - 1, log.size()).clear();   // left over from an old leader
            }
            log.add(e);
        }
        joining = false;
        commitUpTo(Math.min(leaderCommit, prevSeq + entries.size()));
        return new AppendResult(true, term, lastCommitted);
    }

    // ================= Elections (run by the front-end) =================

    @Override
    public synchronized Vote requestVote(long newTerm, boolean firstElection) {
        long lastTerm = log.isEmpty() ? 0 : entry(log.size()).term();
        if (newTerm <= term || (joining && !firstElection)) return new Vote(false, term, lastTerm, log.size());
        stepDown(newTerm);
        return new Vote(true, term, lastTerm, log.size());
    }

    /** Leads from now on, if the term is still the one this replica voted in and a majority follows. */
    @Override
    public boolean lead(long newTerm, List<String> members) throws RemoteException {
        synchronized (leaderLock) {
            synchronized (this) {
                if (newTerm != term) return false;
                leading = true;
                joining = false;
                replicated.clear();
                log.add(new LogEntry(log.size() + 1, newTerm, Operation.newLeader()));
            }
            if (!replicate(newTerm, members)) {
                stepDown(newTerm);
                return false;
            }
            replicate(newTerm, members);
            return true;
        }
    }

    private synchronized void stepDown(long newTerm) {
        term = Math.max(term, newTerm);
        leading = false;
    }

    // ================= Log helpers (callers hold `this`) =================

    private LogEntry entry(long seqNo) {
        return log.get((int) seqNo - 1);
    }

    private void commitUpTo(long seqNo) {
        while (lastCommitted < seqNo) {
            Operation op = entry(++lastCommitted).op();
            // A retry can reach two leaders and so be logged twice. Only the first one counts.
            if (!results.containsKey(op.id)) results.put(op.id, execute(op));
        }
    }

    /** Runs one committed operation on the state machine. */
    private OperationResult execute(Operation op) {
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
                return OperationResult.fail("No result");
            }
        }
    }

    @Override
    public synchronized long getLastCommittedSeqNo() {
        return lastCommitted;
    }

    private static ReplicatedAuction lookup(String rmiName) throws Exception {
        Registry reg = LocateRegistry.getRegistry();
        return (ReplicatedAuction) reg.lookup(rmiName);
    }
}
