package replica;

import common.*;

import java.rmi.server.UnicastRemoteObject;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class ReplicaImpl extends UnicastRemoteObject implements ReplicatedAuction {

    // ----- sequencing & log state (I suggest you keep these and use them) -----
    private boolean isLeader = false;
    private long lastSeqAssigned = 0; // This is used by the leader to assign a seq number to each Operation      
    private long lastCommitted = 0;           
    private long lastApplied = 0;             
    private TreeMap<Long, LogEntry> log = new TreeMap<>(); 

    // ----- state machine (in-memory) -----
    //TODO: declare/initialise state variables
    // ConcurrentHashMap instead of regular HashMap for increased thread safety
    private final Map<Integer, String> registeredUsers = new ConcurrentHashMap<>();
    private final Map<Integer, AuctionItem> activeItems = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> itemOwners = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> highestBidders = new ConcurrentHashMap<>();

    // Atomic counters for IDs
    private final AtomicInteger userIDCounter = new AtomicInteger(0);
    private final AtomicInteger itemIDCounter = new AtomicInteger(0);

    // ----- replica ID and name (keep these) ----
    private final int id;
    private final String myName;   
    public ReplicaImpl(int id, String rmiName) throws RemoteException { this.id = id; this.myName = rmiName; }

    // ================= Auction (read-only calls are executed locally) =================
    @Override 
    public AuctionItem getSpec(int itemID) { 
        //TODO
        return activeItems.get(itemID);
    }

    @Override 
    public AuctionItem[] listItems() 
    { 
        //TODO: 
        return activeItems.values().toArray(new AuctionItem[0]);
    }

    // NOTE: this is now a local function that may be used to update local state 
    private int newAuction(int userID, AuctionSaleItem item)
    {
        //TODO
        if (registeredUsers.containsKey(userID) == false) { // check if user exists (return -1 if false)
            return -1;
        }

        int newItemID = itemIDCounter.incrementAndGet(); // create a new item ID.

        // AuctionItem object created using details from AuctionSaleItem
        AuctionItem auctionItem = new AuctionItem(newItemID, item.name, item.description, item.reservePrice);

        // Store item and record owner
        activeItems.put(newItemID, auctionItem);
        itemOwners.put(newItemID, userID);
        
        return newItemID;
    }

    // NOTE: this is now a local function that may be used to update local state 
    private AuctionResult closeAuction(int userID, int itemID){
        //TODO
        if (activeItems.containsKey(itemID) == false) { // check if item exists (return null if false)
            return null;
        }

        Integer owner = itemOwners.get(itemID);
        if (owner == null || owner.intValue() != userID) { // check if user is owner (return null if false)
            return null;
        }

        // Remove the item from activeItems and its ownership information
        AuctionItem item = activeItems.remove(itemID);
        itemOwners.remove(itemID);

        // Highest bidder logic (0 if none)
        Integer winnerID = highestBidders.remove(itemID);
        int finalWinner;
        if (winnerID == null) {
            finalWinner = 0;
        }
        else {
            finalWinner = winnerID.intValue();
        }

        AuctionResult result = new AuctionResult(itemID, finalWinner, item.highestBid);
        return result;
    }
    // NOTE: this is now a local function that may be used to update local state 
    private boolean bid(int userID, int itemID, int price){
        //TODO
        if (registeredUsers.containsKey(userID) == false) {
            return false;
        }

        AuctionItem item = activeItems.get(itemID);
        if (item == null) {
            return false;
        }

        synchronized (item) {
            if (price > item.highestBid && price >= item.reservePrice) { // new highest bidder logic
                // update highest bid and bidder data
                item.highestBid = price;
                highestBidders.put(itemID, userID);
                return true;
            }
        }

        return false;
    }
    // NOTE: this is now a local function that may be used to update local state 
    private int register(String email) {
        //TODO
        int uid = userIDCounter.incrementAndGet();
        registeredUsers.put(uid, email);
        return uid;
    }
    

    // ================= Replication core =================
    @Override
    public synchronized OperationResult handleClientOperation(Operation op, List<String> memberList) throws RemoteException {
        if (isLeader == false) {
            //This should not happen
            return OperationResult.fail("Not leader");
        }

        //TODO (suggested high-level steps):
        // Step 1: Add the operation to the local log
        long seqNo;
        lastSeqAssigned++;
        seqNo = lastSeqAssigned;
        log.put(seqNo, new LogEntry(seqNo, op));

        // Step 2: Propose the operation to the rest of the replicas in the memberList (i.e., call propose remote method on members *excluding self* and ignore any unreachable replicas)
        int acks = 1; // leader acks self
        int required = majority(memberList.size());

        for (String member : memberList) {
            if (member.equals(myName)) continue;
            try {
                ReplicatedAuction stub = lookup(member);
                stub.propose(seqNo, op);
                acks++;
            } catch (Exception e) { 
                // Ignore unreachable replicas
            }
        }

        // Step 3: If majority of replicas acknowledges (assume leader acks), then:
        if (acks >= required) {
           
            // Step 3.1: Locally execute the operation on self (as the leader) - you may use apply(), set the operation in the log as committed, and update any other state variables, if needed
            LogEntry entry = log.get(seqNo);
            if (entry != null) { entry.committed = true; }
            entry.committed = true;
            lastCommitted = seqNo;

            OperationResult result = apply(op);
            lastApplied = seqNo;

           //Step 3.2 call commitUpTo on all replicas, again ignoring any unreachable replicas) 
            for (String member : memberList) {
                if (member.equals(myName)) continue;
                try {
                    ReplicatedAuction stub = lookup(member);
                    stub.commitUpTo(seqNo);
                } 
                catch (Exception e) { 
                    // Ignore
                }
            }
            return result;
        }

        // Step 4: If a majority quorum is not achieved (or in case of other errors), return OperationResult.fail("") and provide a description of the error in the fail() method
        return OperationResult.fail("Quorum not reached");
    }

    // Helper method to compute the required number of replicas to achieve majority given the number of the members
    private int majority(int n){ 

        return (n/2)+1; 

    }

    @Override
    public synchronized boolean propose(long seqNo, Operation op) {
        // Add the operation to the local Log
        LogEntry existing = log.get(seqNo);
        if (existing == null || existing.committed == false) {
            log.put(seqNo, new LogEntry(seqNo, op));   
            if (seqNo > lastSeqAssigned) lastSeqAssigned = seqNo;
        }
        return true;
    }

    @Override
    public synchronized boolean commitUpTo(long seqNo) {

        //TODO (suggested high-level steps):
        // Step 1: Commit the local log entries upto seqNo if there are no missing log entries
        try {
            long next = lastApplied + 1;
                
        // Step 2: If there are missing entries before seqNo in the local log, pull them from the leader (using getEntriesAfter)
            if (next < seqNo && log.containsKey(seqNo) == false) {
                String leader = findLeaderName();  
                if (leader != null) {
                    try {
                        ReplicatedAuction stub = lookup(leader);
                        List<LogEntry> missing = stub.getEntriesAfter(lastApplied);
                        
                        for (LogEntry e : missing) {
                            log.put(e.seqNo, e);
                        } 

                    }
                    catch (Exception ignored) {
                        // skip unreachable leader
                    }
                }
            }

        // Step 3: Execute and commit the new operation(s) - you may use apply() on each operation
            while (next <= seqNo) {
                LogEntry e = log.get(next);
                
                if (e != null) {
                    e.committed = true;
                    apply(e.op);
                    lastApplied = next;
                    lastCommitted = next;
                    next++;
                } 
                else {
                    break; // still missing data, stop
                }
            }
        } 
        catch (Exception e) {
            e.printStackTrace();
            return false;
        }

        return true;
    }

    // You may use this function to apply operations on the local state
    private OperationResult apply(Operation op){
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
                boolean ok = bid(op.userId, op.itemId, op.reservePrice);
                return OperationResult.bid(ok);
            }
            case CLOSE -> {
                AuctionResult ar = closeAuction(op.userId, op.itemId); // null if not owner
                if (ar == null) 
                    return OperationResult.fail("Auction close not permitted!");
                return OperationResult.close(ar.itemID, ar.winningUser, ar.price);
            }
            default -> { return OperationResult.fail("Unknown op"); }
        }
    }

    // ================= Sync & helpers =================

    @Override public List<LogEntry> getEntriesAfter(long fromSeq) {
        List<LogEntry> out = new ArrayList<>();
        synchronized(this) {
            for (var e : log.tailMap(fromSeq+1).entrySet()) {
                LogEntry le = e.getValue();
                if (le.committed) 
                    out.add(new LogEntry(le.seqNo, le.op)); 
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

    @Override public long getLastCommittedSeqNo() { 
        return lastCommitted; 
    }

    // You may not use this method but it is here if you need it
    // Used to check if a replica is the leader
    @Override public boolean isSequencer() { 
        return isLeader; 
    }

    // Set the replica as a leader or not (isLeader is true: you are leader, isLeader is false: you are not)
    @Override public void setSequencer(boolean isLeader){ 
        this.isLeader = isLeader; 
        if (isLeader) {
            synchronized(this) {
                this.lastSeqAssigned = Math.max(this.lastSeqAssigned, this.lastCommitted);
            }
        }
    }
}
