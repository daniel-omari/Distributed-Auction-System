package frontend;

import io.grpc.stub.StreamObserver;
import common.*;
import replica.*;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.RemoteException;
import java.util.ArrayList;
import java.util.List;

/**
 * The front-end. Clients talk to it over gRPC; it forwards each call to the
 * current sequencer (leader) over RMI and maps the reply back to gRPC.
 *
 * It also tracks replica membership and the current leader, and runs leader
 * election: if a call to the leader fails, it probes the surviving replicas,
 * promotes the one with the most committed operations, and retries. State-mutating
 * calls go through the leader's replication protocol; read-only calls (getSpec,
 * listItems) are answered straight from the leader's local state.
 */
public class FrontEndImpl extends AuctionServiceGrpc.AuctionServiceImplBase implements FrontEndAdmin {

    private volatile String sequencerName = null;
    private final List<String> memberList = new ArrayList<>();

    // ===== FrontEndAdmin (RMI) =====

    @Override
    public String getCurrentSequencerName() throws RemoteException {
        return sequencerName;
    }

    @Override
    public void registerReplica(int id, String rmiName) throws RemoteException {
        synchronized (memberList) {
            if (!memberList.contains(rmiName)) {
                memberList.add(rmiName);
            }
        }

        // The first replica to register becomes the sequencer.
        if (sequencerName == null) {
            try {
                ReplicatedAuction r = lookup(rmiName);
                r.setSequencer(true);
                sequencerName = rmiName;
                System.out.println("Initialized sequencer to " + rmiName);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        System.out.println("Registered replica " + rmiName + "; leader=" + sequencerName);
    }

    // ===== gRPC reads (answered directly by the leader's local state) =====

    @Override
    public void getSpec(GetSpecRequest req, StreamObserver<Item> resp) {
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();
                AuctionItem rmiItem = leader.getSpec(req.getItemId());

                // A missing item yields an Item with default (zero/empty) fields.
                Item grpcItem = (rmiItem == null) ? Item.newBuilder().build() : toGrpcItem(rmiItem);
                resp.onNext(grpcItem);
                resp.onCompleted();
                return;
            } catch (Exception e) {
                // Leader unreachable: elect a new one and retry. Give up only if none survive.
                System.out.println("getSpec failed, electing new leader...");
                electNewLeader();
                if (sequencerName == null) {
                    resp.onError(new RuntimeException("System Unavailable: No replicas found"));
                    return;
                }
            }
        }
    }

    @Override
    public void listItems(Empty req, StreamObserver<ListReply> resp) {
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();
                AuctionItem[] rmiItems = leader.listItems();

                ListReply.Builder replyBuilder = ListReply.newBuilder();
                for (AuctionItem item : rmiItems) {
                    replyBuilder.addItems(toGrpcItem(item));
                }

                resp.onNext(replyBuilder.build());
                resp.onCompleted();
                return;
            } catch (Exception e) {
                System.out.println("listItems failed, electing new leader...");
                electNewLeader();
                if (sequencerName == null) {
                    resp.onError(new RuntimeException("System Unavailable: No replicas found"));
                    return;
                }
            }
        }
    }

    // ===== gRPC state-mutating calls (routed through the leader's replication protocol) =====

    @Override
    public void register(RegisterRequest req, StreamObserver<RegisterReply> resp) {
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();
                Operation op = Operation.register(req.getEmail());
                OperationResult result = leader.handleClientOperation(op, membersSnapshot());

                if (result != null && result.ok) {
                    resp.onNext(RegisterReply.newBuilder().setUserId(result.userId).build());
                    resp.onCompleted();
                    return;
                }

                // Stale leader: force re-election and retry.
                if (isWrongLeader(result)) {
                    throw new RemoteException("Wrong leader");
                }

                resp.onError(new RuntimeException(result != null ? result.error : "Unknown error"));
                return;
            } catch (Exception e) {
                System.out.println("Register failed, electing new leader...");
                electNewLeader();
                if (sequencerName == null) {
                    resp.onError(e);
                    return;
                }
            }
        }
    }

    @Override
    public void newAuction(NewAuctionRequest req, StreamObserver<NewAuctionReply> resp) {
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();
                Operation op = Operation.newAuction(
                        req.getUserId(),
                        req.getName(),
                        req.getDescription(),
                        req.getReservePrice());
                OperationResult result = leader.handleClientOperation(op, membersSnapshot());

                if (result != null && result.ok) {
                    resp.onNext(NewAuctionReply.newBuilder().setItemId(result.itemId).build());
                    resp.onCompleted();
                    return;
                }

                if (isWrongLeader(result)) {
                    throw new RemoteException("Wrong leader");
                }

                resp.onError(new RuntimeException(result != null ? result.error : "Failed"));
                return;
            } catch (Exception e) {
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
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();
                Operation op = Operation.bid(req.getUserId(), req.getItemId(), req.getPrice());
                OperationResult result = leader.handleClientOperation(op, membersSnapshot());

                if (result != null && result.ok) {
                    resp.onNext(BidReply.newBuilder().setSuccess(result.bidOk).build());
                    resp.onCompleted();
                    return;
                } else if (isWrongLeader(result)) {
                    throw new RemoteException("Wrong leader");
                } else {
                    // A genuine rejection (e.g. below reserve) - report it as an unsuccessful bid.
                    resp.onNext(BidReply.newBuilder().setSuccess(false).build());
                    resp.onCompleted();
                    return;
                }
            } catch (Exception e) {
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
        while (true) {
            try {
                ReplicatedAuction leader = lookupLeader();
                Operation op = Operation.close(req.getUserId(), req.getItemId());
                OperationResult result = leader.handleClientOperation(op, membersSnapshot());

                if (result != null && result.ok) {
                    AuctionResult reply = AuctionResult.newBuilder()
                            .setItemId(result.closeItem)
                            .setWinningUser(result.closeWinner)
                            .setPrice(result.closePrice)
                            .build();
                    resp.onNext(reply);
                    resp.onCompleted();
                    return;
                } else if (isWrongLeader(result)) {
                    throw new RemoteException("Wrong leader");
                } else {
                    // Close was refused (wrong owner or already closed) - return a zeroed result.
                    resp.onNext(AuctionResult.newBuilder().build());
                    resp.onCompleted();
                    return;
                }
            } catch (Exception e) {
                electNewLeader();
                if (sequencerName == null) {
                    resp.onError(e);
                    return;
                }
            }
        }
    }

    // ===== Leader election =====

    /**
     * Picks a new sequencer from the surviving replicas. Every reachable replica
     * is demoted, then the one reporting the highest committed sequence number is
     * promoted - so the most up-to-date replica leads and no committed operations
     * are lost. Sets {@code sequencerName} to null if nothing is reachable.
     */
    private synchronized void electNewLeader() {
        System.out.println("Electing new leader...");
        sequencerName = null;

        long maxSeq = -1;
        String bestCandidate = null;

        for (String member : membersSnapshot()) {
            try {
                ReplicatedAuction r = lookup(member);
                long seq = r.getLastCommittedSeqNo();
                r.setSequencer(false);
                if (seq > maxSeq) {
                    maxSeq = seq;
                    bestCandidate = member;
                }
            } catch (Exception e) {
                // Unreachable replica - skip it.
            }
        }

        if (bestCandidate != null) {
            try {
                ReplicatedAuction newLeader = lookup(bestCandidate);
                newLeader.setSequencer(true);
                sequencerName = bestCandidate;
                System.out.println("Elected new sequencer: " + sequencerName);
            } catch (Exception e) {
                System.out.println("Failed to set new sequencer: " + e.getMessage());
            }
        } else {
            System.out.println("FATAL: No reachable replicas found.");
        }
    }

    // ===== Helpers =====

    /** True if the replica replied that it is no longer the leader. */
    private static boolean isWrongLeader(OperationResult result) {
        return result != null && !result.ok && "Not leader".equals(result.error);
    }

    /** A point-in-time copy of the membership list (the leader needs the full set, including itself). */
    private List<String> membersSnapshot() {
        synchronized (memberList) {
            return new ArrayList<>(memberList);
        }
    }

    /** Maps a replica's {@link AuctionItem} onto the generated gRPC {@link Item}. */
    private static Item toGrpcItem(AuctionItem item) {
        return Item.newBuilder()
                .setItemId(item.itemID)
                .setName(item.name)
                .setDescription(item.description)
                .setReservePrice(item.reservePrice)
                .setHighestBid(item.highestBid)
                .build();
    }

    /** Looks up a replica by name in the local RMI registry. */
    private ReplicatedAuction lookup(String rmiName) throws Exception {
        Registry reg = LocateRegistry.getRegistry();
        return (ReplicatedAuction) reg.lookup(rmiName);
    }

    /** Returns a remote reference to the current sequencer, or fails if none is set. */
    private ReplicatedAuction lookupLeader() throws Exception {
        if (sequencerName == null) throw new IllegalStateException("No sequencer set");
        return lookup(sequencerName);
    }
}
