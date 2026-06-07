package client;

import frontend.*;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

/**
 * A small end-to-end smoke test against the replicated front-end. It connects
 * over gRPC exactly as in the single-server version - the replication, ordering,
 * and leader election all happen behind the front-end - and walks through the
 * auction lifecycle plus a few edge cases, printing each outcome.
 */
public class AuctionClient {
    public static void main(String[] args) {
        ManagedChannel ch = ManagedChannelBuilder.forAddress("localhost", 50055)
                .usePlaintext().build();
        var stub = AuctionServiceGrpc.newBlockingStub(ch);

        // Register three users to act as sellers and bidders.
        int alice = stub.register(RegisterRequest.newBuilder().setEmail("alice@lancaster.ac.uk").build()).getUserId();
        int bob   = stub.register(RegisterRequest.newBuilder().setEmail("bob@lancaster.ac.uk").build()).getUserId();
        int carol = stub.register(RegisterRequest.newBuilder().setEmail("carol@lancaster.ac.uk").build()).getUserId();
        System.out.printf("Users -> alice=%d bob=%d carol=%d%n", alice, bob, carol);

        // 1. Open a couple of auctions.
        System.out.println("\n 1. Starting Auctions ");

        // Alice sells a gaming PC with a reserve of 500.
        NewAuctionReply gamingPcReply = stub.newAuction(NewAuctionRequest.newBuilder()
                .setUserId(alice)
                .setName("Gaming Pc")
                .setDescription("High end Gaming Pc")
                .setReservePrice(500)
                .build());

        // Bob sells a camera with a reserve of 100.
        NewAuctionReply cameraReply = stub.newAuction(NewAuctionRequest.newBuilder()
                .setUserId(bob)
                .setName("DSLR Camera")
                .setDescription("Budget DSLR Camera")
                .setReservePrice(100)
                .build());

        int gamingPcId = gamingPcReply.getItemId();
        int cameraId = cameraReply.getItemId();
        System.out.println("Alice created item 'Gaming Pc', ID: " + gamingPcId);
        System.out.println("Bob created item 'DSLR Camera', ID: " + cameraId);

        // 2. Place a few bids from different users.
        System.out.println("\n 2. Placing Bids ");

        boolean b1Success = stub.bid(BidRequest.newBuilder()
                .setUserId(bob).setItemId(gamingPcId).setPrice(600).build()).getSuccess();   // beats reserve
        boolean b2Success = stub.bid(BidRequest.newBuilder()
                .setUserId(carol).setItemId(gamingPcId).setPrice(700).build()).getSuccess();  // outbids Bob
        boolean b3Success = stub.bid(BidRequest.newBuilder()
                .setUserId(alice).setItemId(cameraId).setPrice(150).build()).getSuccess();    // beats reserve

        System.out.println("Bob bids 600 on Gaming Pc: " + (b1Success ? "ACCEPTED" : "REJECTED"));
        System.out.println("Carol bids 700 on Gaming Pc: " + (b2Success ? "ACCEPTED" : "REJECTED"));
        System.out.println("Alice bids 150 on DSLR Camera: " + (b3Success ? "ACCEPTED" : "REJECTED"));

        // 3. List everything, then inspect a single item.
        System.out.println("\n 3. Listing and Inspecting ");

        ListReply list = stub.listItems(Empty.newBuilder().build());
        for (Item item : list.getItemsList()) {
            System.out.printf("Item ID: %d | Name: %s | High Bid: %d%n", item.getItemId(), item.getName(), item.getHighestBid());
        }

        Item spec = stub.getSpec(GetSpecRequest.newBuilder().setItemId(gamingPcId).build());
        System.out.println("Spec Check for Gaming Pc: High Bid is " + spec.getHighestBid() + " (Expected 700)");

        // 4. Close the PC auction. Alice is the owner, so this should succeed.
        System.out.println("\n 4. Closing Auction ");

        AuctionResult res = stub.closeAuction(
            CloseRequest.newBuilder().setUserId(alice).setItemId(gamingPcId).build()
        );
        System.out.printf("Winner: %d | Price: %d%n", res.getWinningUser(), res.getPrice());

        // 5. Exercise the failure paths - each of these should be rejected.
        System.out.println("\n 5. Edge Cases (Failures) ");

        // Bidding on an item that doesn't exist.
        boolean e1 = stub.bid(BidRequest.newBuilder().setUserId(alice).setItemId(9999).setPrice(100).build()).getSuccess();
        System.out.println("Missing item 9999: " + (e1 ? "ACCEPTED" : "REJECTED (Correct)"));

        // Bidding below the reserve price.
        boolean e2 = stub.bid(BidRequest.newBuilder().setUserId(carol).setItemId(cameraId).setPrice(50).build()).getSuccess();
        System.out.println("Carol 50 on Camera: " + (e2 ? "ACCEPTED" : "REJECTED (Correct)"));

        // Bidding below the current highest (the PC sat at 700 before it was closed).
        boolean e3 = stub.bid(BidRequest.newBuilder().setUserId(bob).setItemId(gamingPcId).setPrice(650).build()).getSuccess();
        System.out.println("Bob bids 650 on Gaming Pc: " + (e3 ? "ACCEPTED" : "REJECTED (Correct)"));

        // Closing an auction that's already been closed.
        AuctionResult closeTwice = stub.closeAuction(CloseRequest.newBuilder().setUserId(alice).setItemId(gamingPcId).build());
        System.out.println("Closing twice result: Winner=" + closeTwice.getWinningUser());

        // Closing an auction you don't own.
        AuctionResult badClose = stub.closeAuction(CloseRequest.newBuilder().setUserId(carol).setItemId(cameraId).build());
        System.out.println("Carol closing Camera: Winner=" + badClose.getWinningUser());

        // 6. Quick summary.
        System.out.println("\n--- Summary ---");
        System.out.println("Client tests completed. Check above for ACCEPTED / REJECTED (Correct).");

        ch.shutdown();
    }
}
