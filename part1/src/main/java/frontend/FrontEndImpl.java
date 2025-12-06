package frontend;

import io.grpc.stub.StreamObserver;
import server.*;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.Arrays;

public class FrontEndImpl extends AuctionServiceGrpc.AuctionServiceImplBase {
    private final Auction auction;

    public FrontEndImpl() throws Exception {
        Registry reg = LocateRegistry.getRegistry();
        this.auction = (Auction) reg.lookup("AuctionServer");
    }

    @Override
    public void register(RegisterRequest req, StreamObserver<RegisterReply> resp) {
        try {
            int id = auction.register(req.getEmail());
            resp.onNext(RegisterReply.newBuilder().setUserId(id).build());
            resp.onCompleted();
        } catch (Exception e) { resp.onError(e); }
    }

    @Override
    public void newAuction(NewAuctionRequest req, StreamObserver<NewAuctionReply> resp) {
        // TODO:
        try {
            // Construct an AuctionSaleItem from the gRPC request fields.
            AuctionSaleItem saleItem = new AuctionSaleItem(req.getName(), req.getDescription(), req.getReservePrice());

            // Forward newAuction(userId, item) to the RMI Auction server.
            int newItemId = auction.newAuction(req.getUserId(), saleItem);

            // Build and return a NewAuctionReply with the created itemId.
            NewAuctionReply.Builder reply = NewAuctionReply.newBuilder();
            reply.setItemId(itemId);
            
            resp.onNext(reply);
            resp.onCompleted();
        }

        catch (Exception e) { // error handling
            resp.onError(e);
        }
    }

    @Override
    public void bid(BidRequest req, StreamObserver<BidReply> resp) {
        // TODO:
        try {
            // Forward bid(userId, itemId, price) to the RMI Auction server.
            boolean success = auction.bid(req.getUserId(), req.getItemId(), req.getPrice());

            // Build and return a BidReply with success=true/false.
            BidReply.Builder builder = BidReply.newBuilder();
            builder.setSuccess(success);

            BidReply reply = builder.build();

            resp.onNext(reply);
            resp.onCompleted();
        } catch (Exception e) {
            resp.onError(e);
        }
    }

    @Override
    public void listItems(Empty req, StreamObserver<ListReply> resp) {
        // TODO:
        try {
            // Call auction.listItems() on the RMI server.
            server.AuctionItem[] rmiItems = auction.listItems();
            ListReply.Builder replyBuilder = ListReply.newBuilder();

            // Map each AuctionItem to the gRPC Item message.
            for (server.AuctionItem rmiItem : rmiItems) {

                // Build one gRPC Item from the RMI AuctionItem
                Item.Builder itemBuilder = Item.newBuilder();

                itemBuilder.setItemId(rmiItem.itemID);
                itemBuilder.setName(rmiItem.name);
                itemBuilder.setDescription(rmiItem.description);
                itemBuilder.setReservePrice(rmiItem.reservePrice);
                itemBuilder.setHighestBid(rmiItem.highestBid);

                Item grpcItem = itemBuilder.build();

                replyBuilder.addItems(grpcItem);
            }

            // Build and return a ListReply containing all items.
            ListReply reply = replyBuilder.build();
            resp.onNext(reply);
            resp.onCompleted();
        }
        catch (Exception e) {
            resp.onError(e);
        }
    }

    @Override
    public void getSpec(GetSpecRequest req, StreamObserver<Item> resp) {
        // TODO:
        try {
            // Call auction.getSpec(itemId) on the RMI server.
            server.AuctionItem rmiItem = auction.getSpec(req.getItemId());

            // If null, return an empty Item message.
            Item.Builder itemBuilder = Item.newBuilder();
            if (rmiItem != null) {
                Item emptyItem = builder.build();
                resp.onNext(emptyItem);
                resp.onCompleted();
                return;
            }

            // Otherwise, map fields to a gRPC Item and return it.
            builder.setItemId(rmiItem.itemID);
            builder.setName(rmiItem.name);
            builder.setDescription(rmiItem.description);
            builder.setReservePrice(rmiItem.reservePrice);
            builder.setHighestBid(rmiItem.highestBid);

            Item fullItem = builder.build();
            resp.onNext(fullItem);
            resp.onCompleted();

        } 
        catch (Exception e) {
            resp.onError(e);
        }
    }

    @Override
    public void closeAuction(CloseRequest req, StreamObserver<AuctionResult> resp) {
        // TODO:
        try {
            // Forward closeAuction(userId, itemId) to the RMI Auction server.
            server.AuctionResult rmiResult = auction.closeAuction(req.getUserId(), req.getItemId());

            // If the result is null (e.g., wrong owner or already closed), return
            // an AuctionResult with zeroed fields.
            AuctionResult.Builder builder = AuctionResult.newBuilder();
            if (rmiResult == null) {
                AuctionResult emptyResult = builder.build();  // all fields default to 0
                resp.onNext(emptyResult);
                resp.onCompleted();
                return;
            }

            // Otherwise, map the AuctionResult fields and return them.
            builder.setItemId(rmiResult.itemID);
            builder.setWinningUser(rmiResult.winningUser);
            builder.setPrice(rmiResult.price);

            AuctionResult finalResult = builder.build();
            resp.onNext(finalResult);
            resp.onCompleted();
        
        } 
        catch (Exception e) {
            resp.onError(e);
        }
    }
}
