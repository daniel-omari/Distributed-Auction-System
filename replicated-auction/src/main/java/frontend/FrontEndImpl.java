package frontend;

import common.Operation;
import common.OperationResult;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import replica.AuctionItem;
import replica.ReplicaImpl;
import replica.ReplicatedAuction;
import replica.Vote;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * The front-end. Clients talk to it over gRPC; it forwards each call to the current
 * leader over RMI and maps the reply back to gRPC.
 *
 * It also tracks the replicas and runs the elections. If a call to the leader fails, it
 * asks the replicas for their votes in a new term, and once a majority has answered it
 * makes the one with the most complete log the leader. The call is then repeated. An
 * operation keeps its id, so the replicas recognise one they have already applied.
 */
public class FrontEndImpl extends AuctionServiceGrpc.AuctionServiceImplBase implements FrontEndAdmin {

    private static final int ATTEMPTS = 3;

    private final List<String> members = new ArrayList<>();
    private volatile String leader = null;
    private long term = 0;
    private boolean everLed = false;

    /** A call that goes to the leader. */
    private interface LeaderCall<T> {
        T run(ReplicatedAuction leader) throws Exception;
    }

    // ===== FrontEndAdmin (RMI) =====

    /** Adds a replica. The first one leads, and later ones get the leader's log. */
    @Override
    public synchronized void registerReplica(String rmiName) {
        if (!members.contains(rmiName)) members.add(rmiName);
        try {
            if (leader == null || leader.equals(rmiName) || !lookup(leader).sync(List.copyOf(members))) elect();
        } catch (Exception e) {
            elect();
        }
        System.out.println("Registered " + rmiName + "; leader=" + leader);
    }

    // ===== gRPC reads (answered from the leader's local state) =====

    @Override
    public void getSpec(GetSpecRequest req, StreamObserver<Item> resp) {
        reply(resp, () -> {
            AuctionItem item = atLeader(r -> r.getSpec(req.getItemId()));
            // A missing item yields an Item with default (zero/empty) fields.
            return item == null ? Item.getDefaultInstance() : toGrpcItem(item);
        });
    }

    @Override
    public void listItems(Empty req, StreamObserver<ListReply> resp) {
        reply(resp, () -> {
            ListReply.Builder list = ListReply.newBuilder();
            for (AuctionItem item : atLeader(ReplicatedAuction::listItems)) list.addItems(toGrpcItem(item));
            return list.build();
        });
    }

    // ===== gRPC state-changing calls (replicated by the leader) =====

    @Override
    public void register(RegisterRequest req, StreamObserver<RegisterReply> resp) {
        reply(resp, () -> RegisterReply.newBuilder()
                .setUserId(accepted(Operation.register(req.getEmail())).userId).build());
    }

    @Override
    public void newAuction(NewAuctionRequest req, StreamObserver<NewAuctionReply> resp) {
        reply(resp, () -> NewAuctionReply.newBuilder().setItemId(accepted(Operation.newAuction(
                req.getUserId(), req.getName(), req.getDescription(), req.getReservePrice())).itemId).build());
    }

    @Override
    public void bid(BidRequest req, StreamObserver<BidReply> resp) {
        reply(resp, () -> {
            OperationResult r = replicated(Operation.bid(req.getUserId(), req.getItemId(), req.getPrice()));
            return BidReply.newBuilder().setSuccess(r.ok && r.bidOk).build();
        });
    }

    @Override
    public void closeAuction(CloseRequest req, StreamObserver<AuctionResult> resp) {
        reply(resp, () -> {
            OperationResult r = replicated(Operation.close(req.getUserId(), req.getItemId()));
            // A refused close (wrong owner or already closed) gives a zeroed result.
            return !r.ok ? AuctionResult.getDefaultInstance() : AuctionResult.newBuilder()
                    .setItemId(r.closeItem).setWinningUser(r.closeWinner).setPrice(r.closePrice).build();
        });
    }

    // ===== Talking to the leader =====

    /** Sends one reply, or a gRPC status a client can act on. */
    private static <T> void reply(StreamObserver<T> resp, Callable<T> call) {
        T value;
        try {
            value = call.call();
        } catch (Exception e) {
            resp.onError(Status.fromThrowable(e).asRuntimeException());
            return;
        }
        resp.onNext(value);
        resp.onCompleted();
    }

    private OperationResult accepted(Operation op) {
        OperationResult result = replicated(op);
        if (!result.ok) throw Status.NOT_FOUND.withDescription(result.error).asRuntimeException();
        return result;
    }

    private OperationResult replicated(Operation op) {
        return atLeader(r -> {
            OperationResult result = r.handleClientOperation(op, snapshot());
            if (result.retry) throw new IllegalStateException(result.error);
            return result;
        });
    }

    /** Runs the call at the leader. If that fails, elects a new one and repeats it there. */
    private <T> T atLeader(LeaderCall<T> call) {
        String reason = "no leader";
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            String tried = leader;
            if (tried != null) {
                try {
                    return call.run(lookup(tried));
                } catch (Exception e) {
                    reason = e.getMessage();
                    System.out.println("Call to " + tried + " failed: " + reason);
                }
            }
            if (!replaceLeader(tried)) break;
        }
        throw Status.UNAVAILABLE.withDescription("No majority of replicas is available (" + reason + ")")
                .asRuntimeException();
    }

    // ===== Leader election =====

    /** Elects a new leader, unless another call has already replaced the one that failed. */
    private synchronized boolean replaceLeader(String failed) {
        if (leader != null && !leader.equals(failed)) return true;
        return elect();
    }

    /**
     * Collects votes for a new term and appoints the voter with the most complete log: the
     * latest last term, then the longest. Every committed operation is on a majority of
     * replicas and a majority has to vote, so at least one voter has each of them, and the
     * most complete log has them all.
     */
    private synchronized boolean elect() {
        leader = null;
        term++;
        int votes = 0;
        String best = null;
        Vote bestVote = null;
        for (String member : members) {
            try {
                Vote v = lookup(member).requestVote(term, !everLed);
                if (!v.granted()) {
                    term = Math.max(term, v.term());    // behind after a restart: catch up for next time
                    continue;
                }
                votes++;
                if (bestVote == null || v.lastTerm() > bestVote.lastTerm()
                        || (v.lastTerm() == bestVote.lastTerm() && v.lastSeq() > bestVote.lastSeq())) {
                    best = member;
                    bestVote = v;
                }
            } catch (Exception e) {
                // Unreachable replica - skip it.
            }
        }
        if (best == null || votes < ReplicaImpl.majority(members.size())) {
            System.out.println("No leader: " + votes + " of " + members.size() + " replicas could vote");
            return false;
        }
        try {
            if (lookup(best).lead(bestVote.term(), List.copyOf(members))) {
                leader = best;
                everLed = true;
                System.out.println("Elected " + best + " for term " + bestVote.term());
                return true;
            }
        } catch (Exception e) {
            System.out.println(best + " failed while taking over: " + e.getMessage());
        }
        return false;
    }

    // ===== Helpers =====

    private synchronized List<String> snapshot() {
        return List.copyOf(members);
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

    private static ReplicatedAuction lookup(String rmiName) throws Exception {
        Registry reg = LocateRegistry.getRegistry();
        return (ReplicatedAuction) reg.lookup(rmiName);
    }
}
