package client;

import frontend.*;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

// A sample client which performs basic checks

public class AuctionClient {
    public static void main(String[] args) {
        ManagedChannel ch = ManagedChannelBuilder.forAddress("localhost", 50055)
                .usePlaintext().build();
        var stub = AuctionServiceGrpc.newBlockingStub(ch);

        // Register three users
        int alice = stub.register(RegisterRequest.newBuilder().setEmail("alice@lancaster.ac.uk").build()).getUserId();
        int bob   = stub.register(RegisterRequest.newBuilder().setEmail("bob@lancaster.ac.uk").build()).getUserId();
        int carol = stub.register(RegisterRequest.newBuilder().setEmail("carol@lancaster.ac.uk").build()).getUserId();
        System.out.printf("Users -> alice=%d bob=%d carol=%d%n", alice, bob, carol);

        // TODO:  make sure to test the functionality before submitting!
 
        // 1. Start a few auctions using one or more of the registered users.
        //    - Construct and send NewAuctionRequest messages.
        System.out.println("\n 1. Starting Auctions ");

        // Alice sells a Gaming PC (reserve 500)
        NewAuctionRequest.Builder gamingPcReqB = NewAuctionRequest.newBuilder();
        gamingPcReqB.setUserId(alice);
        gamingPcReqB.setName("Gaming Pc");
        gamingPcReqB.setDescription("High end Gaming Pc");
        gamingPcReqB.setReservePrice(500);

        NewAuctionRequest gamingPcReq = gamingPcReqB.build();
        NewAuctionReply gamingPcReply = stub.newAuction(gamingPcReq);

        // Bob sells a camera (reserve 100)
        NewAuctionRequest.Builder cameraReqB = NewAuctionRequest.newBuilder();
        cameraReqB.setUserId(bob);
        cameraReqB.setName("DSLR Camera");
        cameraReqB.setDescription("Budget DSLR Camera");
        cameraReqB.setReservePrice(100);

        NewAuctionRequest cameraReq = cameraReqB.build();
        NewAuctionReply cameraReply = stub.newAuction(cameraReq);

        //    - Print returned item IDs.
        int gamingPcId = gamingPcReply.getItemId();
        int cameraId = cameraReply.getItemId();
        System.out.println("Alice created item 'Gaming Pc', ID: " + gamingPcId);
        System.out.println("Bob created item 'DSLR Camera', ID: " + cameraId);

        // 2. Have multiple users place bids on these items.
        //    - Use BidRequest messages.
        
        System.out.println("\n 2. Placing Bids ");
        
        // Bob bids 600 on Gaming Pc (should succeed)
        BidRequest.Builder b1Builder = BidRequest.newBuilder();
        b1Builder.setUserId(bob);
        b1Builder.setItemId(gamingPcId);
        b1Builder.setPrice(600);

        BidRequest b1Req = b1Builder.build();
        BidReply b1Reply = stub.bid(b1Req);

        // Carol bids 700 on Gaming Pc (should succeed, higher than Bob)
        BidRequest.Builder b2Builder = BidRequest.newBuilder();
        b2Builder.setUserId(carol);
        b2Builder.setItemId(gamingPcId);
        b2Builder.setPrice(700);

        BidRequest b2Req = b2Builder.build();
        BidReply b2Reply = stub.bid(b2Req);

        // Alice bids 150 on Camera (should succeed)
        BidRequest.Builder b3Builder = BidRequest.newBuilder();
        b3Builder.setUserId(alice);
        b3Builder.setItemId(cameraId);
        b3Builder.setPrice(150);

        BidRequest b3Req = b3Builder.build();
        BidReply b3Reply = stub.bid(b3Req);

        //    - Print whether each bid was accepted or rejected.
        boolean b1Success = b1Reply.getSuccess();
        boolean b2Success = b2Reply.getSuccess();
        boolean b3Success = b3Reply.getSuccess();

        System.out.println("Bob bids 600 on Gaming Pc: " + (b1Success ? "ACCEPTED" : "REJECTED"));
        System.out.println("Carol bids 700 on Gaming Pc: " + (b2Success ? "ACCEPTED" : "REJECTED"));
        System.out.println("Alice bids 150 on DSLR Camera: " + (b3Success ? "ACCEPTED" : "REJECTED"));

        // 3. Test listing and inspecting items.
        //    - Call listItems() to verify current highest bids and reserve prices.
        System.out.println("\n 3. Listing and Inspecting ");

        ListReply list = stub.listItems(Empty.newBuilder().build());
        for (Item item : list.getItemsList()) {
            System.out.printf("Item ID: %d | Name: %s | High Bid: %d%n", item.getItemId(), item.getName(), item.getHighestBid());
        }

        //    - Optionally call getSpec() for a specific item.
        Item spec = stub.getSpec(GetSpecRequest.newBuilder().setItemId(gamingPcId).build());
        System.out.println("Spec Check for Gaming Pc: High Bid is " + spec.getHighestBid() + " (Expected 700)");



        // 4. Close an auction.
        //    - Ensure only the creator can close it.
        System.out.println("\n 4. Closing Auction ");

        AuctionResult res = stub.closeAuction(
            CloseRequest.newBuilder().setUserId(alice).setItemId(gamingPcId).build()
        );

        //    - Print the returned AuctionResult.
        System.out.printf("Winner: %d | Price: %d%n", res.getWinningUser(), res.getPrice());


        // 5. Try edge cases:
        //    - Bidding on a non-existent item.
        //    - Bidding below reserve price.
        //    - Closing an auction twice.
        //    - Closing an auction by a non-owner.
        System.out.println("\n 5. Edge Cases (Failures) ");

        // Bidding on missing item
        BidRequest.Builder e1Builder = BidRequest.newBuilder();
        e1Builder.setUserId(alice);
        e1Builder.setItemId(9999);
        e1Builder.setPrice(100);
        
        boolean e1 = stub.bid(e1Builder.build()).getSuccess();
        System.out.println("Missing item 9999: " + (e1 ? "ACCEPTED" : "REJECTED (Correct)"));

        // Bidding below reserve
         BidRequest.Builder e2Builder = BidRequest.newBuilder();
        e2Builder.setUserId(carol);
        e2Builder.setItemId(cameraId);
        e2Builder.setPrice(50);

        boolean e2 = stub.bid(e2Builder.build()).getSuccess();
        System.out.println("Carol 50 on Camera: " + (e2 ? "ACCEPTED" : "REJECTED (Correct)"));

        // Bidding below current highest (Bob bids 650, current high is 700)
        BidRequest.Builder e3Builder = BidRequest.newBuilder();
        e3Builder.setUserId(bob);
        e3Builder.setItemId(gamingPcId);
        e3Builder.setPrice(650);

        boolean e3 = stub.bid(e3Builder.build()).getSuccess();
        System.out.println("Bob bids 650 on Gaming Pc: " + (e3 ? "ACCEPTED" : "REJECTED (Correct)"));

        // Closing auction twice
        CloseRequest.Builder e4Builder = CloseRequest.newBuilder();
        e4Builder.setUserId(alice);
        e4Builder.setItemId(gamingPcId);

        AuctionResult closeTwice = stub.closeAuction(e4Builder.build());
        System.out.println("Closing twice result: Winner=" + closeTwice.getWinningUser());
        
        // Non-owner tries closing
        CloseRequest.Builder e5Builder = CloseRequest.newBuilder();
        e5Builder.setUserId(carol);
        e5Builder.setItemId(cameraId);

        AuctionResult badClose = stub.closeAuction(e5Builder.build());
        System.out.println("Carol closing Camera: Winner=" + badClose.getWinningUser());

        // 6. Print a summary
        System.out.println("\n--- Summary ---");
        System.out.println("Client tests completed. Check above for ACCEPTED / REJECTED (Correct).");

        ch.shutdown();
    }
}
