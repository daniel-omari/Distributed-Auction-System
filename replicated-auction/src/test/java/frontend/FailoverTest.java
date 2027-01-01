package frontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;

import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import replica.ReplicaImpl;
import replica.TestRegistry;

/** The whole system as a client sees it: gRPC calls while replicas crash and restart. */
@Timeout(60)
class FailoverTest {

    private FrontEndImpl frontEnd;
    private Server server;
    private ManagedChannel channel;
    private AuctionServiceGrpc.AuctionServiceBlockingStub client;
    private final List<ReplicaImpl> replicas = new ArrayList<>();

    @BeforeEach
    void start() throws Exception {
        frontEnd = new FrontEndImpl();
        for (int i = 0; i < 3; i++) {
            replicas.add(null);
            startReplica(i);
        }
        server = InProcessServerBuilder.forName("auction").addService(frontEnd).build().start();
        channel = InProcessChannelBuilder.forName("auction").build();
        client = AuctionServiceGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void stop() throws Exception {
        channel.shutdownNow();
        server.shutdownNow();
        for (int i = 0; i < 3; i++) if (replicas.get(i) != null) crash(i);
    }

    private void startReplica(int i) throws Exception {
        ReplicaImpl r = new ReplicaImpl("failover-" + i);
        replicas.set(i, r);
        TestRegistry.bind("failover-" + i, r);
        frontEnd.registerReplica("failover-" + i);
    }

    /** The name stays in the registry, pointing at nothing, as it does when a process dies. */
    private void crash(int i) throws Exception {
        UnicastRemoteObject.unexportObject(replicas.get(i), true);
        replicas.set(i, null);
    }

    private int register(String email) {
        return client.register(RegisterRequest.newBuilder().setEmail(email).build()).getUserId();
    }

    @Test
    void acknowledgedWorkSurvivesEveryReplicaBeingReplacedInTurn() throws Exception {
        int seller = register("seller@example.com");
        int item = client.newAuction(NewAuctionRequest.newBuilder()
                .setUserId(seller).setName("Lamp").setReservePrice(10).build()).getItemId();

        for (int i = 0; i < 3; i++) {
            crash(i);
            assertTrue(client.bid(BidRequest.newBuilder()
                    .setUserId(seller).setItemId(item).setPrice(20 + i).build()).getSuccess());
            startReplica(i);
        }

        // None of the original replicas is left, and the auction is still there.
        assertEquals(22, client.getSpec(GetSpecRequest.newBuilder().setItemId(item).build()).getHighestBid());
        assertEquals(2, register("next@example.com"));
    }

    @Test
    void withoutAMajorityNothingIsAccepted() throws Exception {
        register("a@example.com");
        crash(1);
        crash(2);
        StatusRuntimeException e = assertThrows(StatusRuntimeException.class, () -> register("b@example.com"));
        assertEquals(Status.Code.UNAVAILABLE, e.getStatus().getCode());

        // Neither replica that comes back has the log, so neither may vote. Nothing is accepted
        // until the survivor leads again, and it can't without a vote from a replica that knows.
        startReplica(1);
        assertThrows(StatusRuntimeException.class, () -> register("c@example.com"));
    }

    @Test
    void anUnknownSellerIsNotFound() {
        StatusRuntimeException e = assertThrows(StatusRuntimeException.class, () -> client.newAuction(
                NewAuctionRequest.newBuilder().setUserId(99).setName("Lamp").build()));
        assertEquals(Status.Code.NOT_FOUND, e.getStatus().getCode());
    }

    @Test
    void concurrentClientsNeverShareAnIdWhenTheLeaderCrashes() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        Set<Integer> ids = ConcurrentHashMap.newKeySet();
        List<Callable<Void>> calls = new ArrayList<>();
        for (int n = 0; n < 200; n++) {
            String email = n + "@example.com";
            calls.add(() -> { ids.add(register(email)); return null; });
        }
        calls.add(50, () -> { crash(0); return null; });
        for (Future<Void> f : pool.invokeAll(calls)) f.get();
        pool.shutdown();

        // 200 registrations, 200 different ids, and none skipped or applied twice.
        assertEquals(200, ids.size());
        assertEquals(201, register("last@example.com"));
    }
}
