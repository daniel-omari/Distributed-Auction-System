package frontend;

import io.grpc.stub.StreamObserver;
import common.*;
import replica.*;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
// import java.rmi.server.Operation;
import java.rmi.RemoteException;

import java.util.ArrayList;
import java.util.List;

public class FrontEndImpl extends AuctionServiceGrpc.AuctionServiceImplBase implements FrontEndAdmin {


    //TODO:
    // Add state variables
    private volatile String sequencerName = null;
    private final List<String> memberList = new ArrayList<>(); // list to keep track of replicas

    // === FrontEndAdmin ===
    @Override 
    public String getCurrentSequencerName() throws RemoteException 
    { 
        return sequencerName; 
    }

    @Override 
    public void registerReplica(int id, String rmiName) throws RemoteException {
        //TODO:
        // Add the new member to the list of members
        synchronized (memberList) {
            if (memberList.contains(rmiName) == false) {
                memberList.add(rmiName);
            }
        }

        // If no sequencer (leader) assigned, make the first one to register the sequencer by calling setSequencer(true) on the replica
        if (sequencerName == null) {
            try {
                ReplicatedAuction r = lookup(rmiName);

                // this replica is now the leader and update tracking
                r.setSequencer(true);
                sequencerName = rmiName;
                System.out.println("Initialized sequencer to " + rmiName);

            } 
            catch (Exception e) {
                e.printStackTrace();
            }
        }

        System.out.println("Registered replica " + rmiName + "; leader=" + sequencerName);
    }

    @Override
    public void getSpec(GetSpecRequest req, StreamObserver<Item> resp) {
        //TODO:
        // Call getSpec directly on the current sequencer
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();
                AuctionItem rmiItem = leader.getSpec(req.getItemId());

                Item.Builder builder = Item.newBuilder();
                if (rmiItem != null) {
                    builder.setItemId(rmiItem.itemID);
                    builder.setName(rmiItem.name);
                    builder.setDescription(rmiItem.description);
                    builder.setReservePrice(rmiItem.reservePrice);
                    builder.setHighestBid(rmiItem.highestBid);
                }

                resp.onNext(builder.build());
                resp.onCompleted();
                return;
            }
            catch (Exception e) {
                // Handle any errors (you may need to elect a new leader if the current one has crashed)
                System.out.println("getSpec failed, electing new leader...");

                // I suggest you implement leader election in the skeleton method provided below (electNewLeader)
                // NOTE: if you elect a new leader, you have to call getSpec on the new leader
                electNewLeader();

                if (sequencerName == null) { // if new leader could not be elected, print error
                    resp.onError(new RuntimeException("System Unavailable: No replicas found"));
                    return;
                }
            }
        }
    }


    // ===== gRPC: READS (direct to leader's Auction API) =====
    @Override
    public void listItems(Empty req, StreamObserver<ListReply> resp) {
        //TODO:
        //Call listItems on the current sequencer
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();
                AuctionItem[] rmiItems = leader.listItems();

                ListReply.Builder replyBuilder = ListReply.newBuilder();

                for (AuctionItem item : rmiItems) {
                    Item.Builder itemBuilder = Item.newBuilder();

                    itemBuilder.setItemId(item.itemID);
                    itemBuilder.setName(item.name);
                    itemBuilder.setDescription(item.description);
                    itemBuilder.setReservePrice(item.reservePrice);
                    itemBuilder.setHighestBid(item.highestBid);

                    replyBuilder.addItems(itemBuilder.build());
                }

                resp.onNext(replyBuilder.build());
                resp.onCompleted();
                return;
            }

            // Handle any errors (you may need to elect a new leader if the current one has crashed)
            catch (Exception e) {
                System.out.println("listItems failed, electing new leader...");

                // I suggest you implement leader election in the skeleton method provided below (electNewLeader)
                // NOTE: if you elect a new leader, you have to call listItems on the new leader
                electNewLeader();

                if (sequencerName == null) {
                    resp.onError(new RuntimeException("System Unavailable: No replicas found"));
                    return;
                }
            }
        }
    }

    @Override
    public void register(RegisterRequest req, StreamObserver<RegisterReply> resp) {

        //TODO: Suggested (high-level) steps
        // Step 1: Lookup the current sequencer (leader)
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();

                // Step 2: Create an Operation object (you can do: op = Operation.register(req.getEmail()))
                common.Operation op = common.Operation.register(req.getEmail());

                // Step 3: Call the handleClientOperation on the leader, passing the operation and current list of members (including leader)
                List<String> membersSnapshot;
                synchronized (memberList) {
                    membersSnapshot = new ArrayList<>(memberList);
                }

                OperationResult result = leader.handleClientOperation(op, membersSnapshot);

                // Step 4: Collect OperationResult returned by the call and return it back to the client using gRPC
                if (result != null && result.ok) {
                    
                    RegisterReply.Builder replyBuilder = RegisterReply.newBuilder();
                    replyBuilder.setUserId(result.userId);
                    RegisterReply reply = replyBuilder.build();

                    resp.onNext(reply);
                    resp.onCompleted();
                    return;
                }

                // NOTE: you must handle leader failure (elect new one and repeat step 3 on the new leader)
                if (result != null && result.ok == false && "Not leader".equals(result.error)) {
                    throw new RemoteException("Wrong leader");
                }

                // Unexpected result error handling
                resp.onError(new RuntimeException(result != null ? result.error : "Unknown error"));
                return;
            }
            catch (Exception e) {
                System.out.println("Register failed, electing new leader...");
                electNewLeader();

                if (sequencerName == null) {
                    resp.onError(e);
                    return;
                }
            }
        }
    }

    // ===== gRPC: State-mutating calls =====
    @Override
    public void newAuction(NewAuctionRequest req, StreamObserver<NewAuctionReply> resp) {
        //TODO: Suggested (high-level) steps
        // Step 1: Lookup the current sequencer (leader)
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();

                // Step 2: Create an Operation object (you can do: op = Operation.newAuction(...))
                common.Operation op = common.Operation.newAuction(
                    req.getUserId(), 
                    req.getName(), 
                    req.getDescription(), 
                    req.getReservePrice()
                );

                // Step 3: Call the handleClientOperation on the leader, passing the operation and current list of members (including leader)
                List<String> currentMembers;
                synchronized (memberList) {
                    currentMembers = new ArrayList<>(memberList);
                }

                OperationResult result = leader.handleClientOperation(op, currentMembers);

                // Step 4: Collect OperationResult returned by the call and return it back to the client using gRPC
                if (result != null && result.ok) {
                NewAuctionReply.Builder builder = NewAuctionReply.newBuilder();
                builder.setItemId(result.itemId);

                NewAuctionReply reply = builder.build();
                resp.onNext(reply);
                resp.onCompleted();
                return;
                }

                // NOTE: you must handle leader failure (elect new one and repeat step 3 on the new leader)
                if (result != null && result.ok == false && "Not leader".equals(result.error)) {
                    throw new RemoteException("Wrong leader");
                }

                // Unexpected error handling (from replica)
                resp.onError(new RuntimeException(result != null ? result.error : "Failed"));
                return;
            }
            catch (Exception e) {
                System.out.println("newAuction failed, electing new leader...");
                electNewLeader();

                if (sequencerName == null) {
                    resp.onError(e);
                    return;
                }
            }
        }
    }

    @Override
    public void bid(BidRequest req, StreamObserver<BidReply> resp) {
        //TODO: Suggested (high-level) steps
        while (true) {
            try {
                // Step 1: Lookup the current sequencer (leader)
                ReplicatedAuction leader = lookupLeader();

                // Step 2: Create an Operation object (you can do: op = Operation.bid(req.getUserId(), ...))
                common.Operation op = common.Operation.bid(req.getUserId(), req.getItemId(), req.getPrice());

                List<String> currentMembers;
                synchronized (memberList) {
                    currentMembers = new ArrayList<>(memberList);
                }

                // Step 3: Call the handleClientOperation on the leader, passing the operation and current list of members (including leader)
                OperationResult result = leader.handleClientOperation(op, currentMembers);

                // Step 4: Collect OperationResult returned by the call and return it back to the client using gRPC
                if (result != null && result.ok) {
                    BidReply.Builder builder = BidReply.newBuilder();
                    builder.setSuccess(result.bidOk);

                    BidReply reply = builder.build();
                    resp.onNext(reply);
                    resp.onCompleted();
                    return;
                }

                // NOTE: you must handle leader failure (elect new one and repeat step 3 on the new leader)
                else if (result != null && result.ok == false && "Not leader".equals(result.error)) {
                    throw new RemoteException("Wrong leader");
                }

                else {
                    BidReply.Builder builder = BidReply.newBuilder();
                    builder.setSuccess(false);

                    BidReply reply = builder.build();
                    resp.onNext(reply);
                    resp.onCompleted();
                    return;
                }

            }
            catch (Exception e) {
                electNewLeader();
                if (sequencerName == null) {
                    resp.onError(e);
                    return;
                }
            }
            
        }
    }
    

    @Override
    public void closeAuction(CloseRequest req, StreamObserver<AuctionResult> resp) {
        //TODO: Suggested (high-level) steps
        while (true) {
            try {
                // Step 1: Lookup the current sequencer (leader)
                ReplicatedAuction leader = lookupLeader();

                // Step 2: Create an Operation object (you can do: op = Operation.close(req.getUserId(), ...))
                common.Operation op = common.Operation.close(req.getUserId(), req.getItemId());

                List<String> currentMembers;
                synchronized (memberList) {
                    currentMembers = new ArrayList<>(memberList);
                }

                // Step 3: Call the handleClientOperation on the leader, passing the operation and current list of members (including leader)
                OperationResult result = leader.handleClientOperation(op, currentMembers);

                // Step 4: Collect OperationResult returned by the call and return it back to the client using gRPC
                if (result != null && result.ok) {
                    AuctionResult.Builder builder = AuctionResult.newBuilder();
                    builder.setItemId(result.closeItem);
                    builder.setWinningUser(result.closeWinner);
                    builder.setPrice(result.closePrice);

                    AuctionResult reply = builder.build();
                    resp.onNext(reply);
                    resp.onCompleted();
                    return;
                }

                // NOTE: you must handle leader failure (elect new one and repeat step 3 on the new leader)
                else if (result != null && result.ok == false && "Not leader".equals(result.error)) {
                    throw new RemoteException("Wrong leader");
                }
                
                else {
                    AuctionResult.Builder builder = AuctionResult.newBuilder();
                    AuctionResult reply = builder.build();

                    resp.onNext(reply);
                    resp.onCompleted();
                    return;
                }
            }
            catch (Exception e) {
                electNewLeader();

                if (sequencerName == null) {
                    resp.onError(e);
                    return;
                }
            }
        }
    }

    // I suggest implementing leader election in this method and calling from other methods when needed
    private synchronized void electNewLeader() {
        //TODO:
        System.out.println("Electing new leader...");
        sequencerName = null;

        long maxSeq = -1;
        String bestCandidate = null;

        List<String> snapshot;
        synchronized(memberList) {
            snapshot = new ArrayList<>(memberList);
        }

        // probe all members, pick the replica that reports the highest lastCommitted (if tie → pick any)
        for (String member : snapshot) {
            try {
                ReplicatedAuction r = lookup(member);
                long seq = r.getLastCommittedSeqNo();

                // Call setSequencer(false) on the others
                r.setSequencer(false);

                if (seq > maxSeq) {
                    maxSeq = seq;
                    bestCandidate = member;
                }
            }
            catch (Exception e) {
            }
        }

        // Call setSequencer(true) on the selected replica
        if (bestCandidate != null) {
            try {
                ReplicatedAuction newLeader = lookup(bestCandidate);
                newLeader.setSequencer(true);
                sequencerName = bestCandidate;
                System.out.println("Elected new sequencer: " + sequencerName);
            }
            catch (Exception e) {
                System.out.println("Failed to set new sequencer: " + e.getMessage());
            }
        }
        else {
            System.out.println("FATAL: No reachable replicas found.");
        }
    }
    
    // ===== Helpers that may be useful =====
    
    // Looks up and returns a remote reference to the specified replica in the local RMI registry.
    private ReplicatedAuction lookup(String rmiName) throws Exception {
        Registry reg = LocateRegistry.getRegistry();
        return (ReplicatedAuction) reg.lookup(rmiName);
    }

    // Looks up and returns a remote reference to the current sequencer
    private ReplicatedAuction lookupLeader() throws Exception {
        if (sequencerName == null) throw new IllegalStateException("No sequencer set");
        return lookup(sequencerName);
    }

}
