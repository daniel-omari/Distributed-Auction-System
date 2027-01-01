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

import java.rmi.server.RemoteObject;
import java.rmi.server.UnicastRemoteObject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import server.Auction;
import server.AuctionImpl;

/** A client's view: gRPC to the front-end, and real RMI from there to the auction. */
class FrontEndImplTest {

    private AuctionImpl auction;
    private Server server;
    private ManagedChannel channel;
    private AuctionServiceGrpc.AuctionServiceBlockingStub client;

    @BeforeEach
    void start() throws Exception {
        auction = new AuctionImpl();
        server = InProcessServerBuilder.forName("auction")
                .addService(new FrontEndImpl((Auction) RemoteObject.toStub(auction))).build().start();
        channel = InProcessChannelBuilder.forName("auction").build();
        client = AuctionServiceGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void stop() throws Exception {
        channel.shutdownNow();
        server.shutdownNow();
        UnicastRemoteObject.unexportObject(auction, true);
    }

    private static Status.Code codeOf(org.junit.jupiter.api.function.Executable call) {
        return assertThrows(StatusRuntimeException.class, call).getStatus().getCode();
    }

    @Test
    void anAuctionFromStartToFinish() {
        int alice = client.register(RegisterRequest.newBuilder().setEmail("alice@example.com").build()).getUserId();
        int bob = client.register(RegisterRequest.newBuilder().setEmail("bob@example.com").build()).getUserId();
        int item = client.newAuction(NewAuctionRequest.newBuilder()
                .setUserId(alice).setName("Lamp").setReservePrice(10).build()).getItemId();
        assertTrue(client.bid(BidRequest.newBuilder()
                .setUserId(bob).setItemId(item).setPrice(25).build()).getSuccess());
        assertEquals(25, client.listItems(Empty.getDefaultInstance()).getItems(0).getHighestBid());

        AuctionResult result = client.closeAuction(CloseRequest.newBuilder().setUserId(alice).setItemId(item).build());
        assertEquals(bob, result.getWinningUser());
    }

    @Test
    void anUnknownSellerIsNotFound() {
        assertEquals(Status.Code.NOT_FOUND, codeOf(() -> client.newAuction(
                NewAuctionRequest.newBuilder().setUserId(9).setName("Lamp").build())));
    }

    @Test
    void aDeadAuctionServerIsUnavailable() throws Exception {
        UnicastRemoteObject.unexportObject(auction, true);
        assertEquals(Status.Code.UNAVAILABLE, codeOf(() -> client.listItems(Empty.getDefaultInstance())));
        auction = new AuctionImpl();
    }
}
