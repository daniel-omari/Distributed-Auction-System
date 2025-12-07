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

        /*  Logic got a bit messy here basically:

        "gamingPcReqB" - constructs the request (its the "builder" of the request)
        "gamingPcReq" - the builder as a final message object (to be sent to the server)
        "gamingPcReply" - server's reply
        "gamingPcId" - is the auction ID the server assigned
        
        */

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
        System.out.println("\n 3. Listing Items ");
        ListReply list = stub.listItems(Empty.newBuilder().build());
        for (Item item : list.getItemsList()) {
            System.out.printf("Item ID: %d | Name: %s | High Bid: %d%n", item.getItemId(), item.getName(), item.getHighestBid());
        }

        //    - Optionally call getSpec() for a specific item.
        Item spec = stub.getSpec(GetSpecRequest.newBuilder().setItemId(gamingPcId).build());
        System.out.println("Spec Check for Gaming Pc: High Bid is " + spec.getHighestBid() + " (Expected 700)");


        // 4. Close an auction.
        System.out.println("\n 4. Closing Auction ");

        //    - Ensure only the creator can close it. (Alice closes pc auction)
        AuctionResult res = stub.closeAuction(
            CloseRequest.newBuilder().setUserId(alice).setItemId(gamingPcId).build()
        );

        //    - Print the returned AuctionResult.
        System.out.printf("Winner: %d | Price: %d%n", res.getWinningUser(), res.getPrice());


        // 5. Try edge cases:

        System.out.println("\n 5. Edge Cases ");

        //    - Bidding on a non-existent item.
        boolean e1 = stub.bid(BidRequest.newBuilder().setUserId(alice).setItemId(9999).setPrice(100).build()).getSuccess();
        System.out.println("Missing item 9999: " + (e1 ? "ACCEPTED" : "REJECTED (Correct)"));

        //    - Bidding below reserve price.
        boolean e2 = stub.bid(BidRequest.newBuilder().setUserId(carol).setItemId(cameraId).setPrice(50).build()).getSuccess();
        System.out.println("Carol 50 on Camera: " + (e2 ? "ACCEPTED" : "REJECTED (Correct)"));

        //    - Closing an auction twice.
        AuctionResult closeTwice = stub.closeAuction(CloseRequest.newBuilder().setUserId(alice).setItemId(gamingPcId).build());
        System.out.println("Closing twice result: Winner=" + closeTwice.getWinningUser());
        
        //    - Closing an auction by a non-owner.
        AuctionResult badClose = stub.closeAuction(CloseRequest.newBuilder().setUserId(carol).setItemId(gamingPcId).build());
        System.out.println("Carol closing Gaming Pc: Winner=" + badClose.getWinningUser());


        // 6. Print a summary of expected vs. actual outcomes for basic validation.
        System.out.println("\n Summary ");
        System.out.println("If you see Accept, Reject, Correct, and a Winner ID above, the client test passed.");

        ch.shutdown();
    }
}
