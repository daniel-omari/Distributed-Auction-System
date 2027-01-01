package gateway.grpc;

import frontend.AuctionServiceGrpc;
import frontend.Empty;
import frontend.ListReply;
import frontend.NewAuctionReply;
import frontend.NewAuctionRequest;
import gateway.service.UnknownUserException;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertThrows;

// The adapter against a real gRPC server that refuses one call and never answers another.
@Timeout(10)
class GrpcAuctionBackendTest {

    private Server server;
    private ManagedChannel channel;
    private GrpcAuctionBackend backend;

    @BeforeEach
    void start() throws Exception {
        server = InProcessServerBuilder.forName("cluster").addService(new AuctionServiceGrpc.AuctionServiceImplBase() {
            @Override
            public void newAuction(NewAuctionRequest req, StreamObserver<NewAuctionReply> resp) {
                resp.onError(Status.NOT_FOUND.asRuntimeException());
            }

            @Override
            public void listItems(Empty req, StreamObserver<ListReply> resp) {
                // Hangs: no reply, ever.
            }
        }).build().start();
        channel = InProcessChannelBuilder.forName("cluster").build();
        backend = new GrpcAuctionBackend(AuctionServiceGrpc.newBlockingStub(channel), Duration.ofMillis(300));
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void aHangingClusterTimesOut() {
        assertThrows(BackendUnavailableException.class, backend::listItems);
    }

    @Test
    void notFoundIsNotReportedAsAnOutage() {
        assertThrows(UnknownUserException.class, () -> backend.createAuction(9, "PC", "", 0));
    }
}
