package frontend;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import server.*;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

/**
 * gRPC service implementation that acts as an adapter in front of the RMI auction
 * server. Each gRPC call is translated into the equivalent RMI call, and the RMI
 * result is mapped back into the gRPC reply types. An RMI failure reaches the client
 * as UNAVAILABLE, and an unknown seller as NOT_FOUND.
 */
public class FrontEndImpl extends AuctionServiceGrpc.AuctionServiceImplBase {
    private final Auction auction;

    public FrontEndImpl() throws Exception {
        Registry reg = LocateRegistry.getRegistry();
        this.auction = (Auction) reg.lookup("AuctionServer");
    }

    FrontEndImpl(Auction auction) {
        this.auction = auction;
    }

    private static Throwable unavailable(Exception e) {
        return Status.UNAVAILABLE.withDescription("The auction server did not answer").withCause(e).asRuntimeException();
    }

    @Override
    public void register(RegisterRequest req, StreamObserver<RegisterReply> resp) {
        try {
            int id = auction.register(req.getEmail());
            resp.onNext(RegisterReply.newBuilder().setUserId(id).build());
            resp.onCompleted();
        } catch (Exception e) {
            resp.onError(unavailable(e));
        }
    }

    @Override
    public void newAuction(NewAuctionRequest req, StreamObserver<NewAuctionReply> resp) {
        try {
            // Repackage the request fields into the RMI sale-item type and forward it.
            AuctionSaleItem saleItem = new AuctionSaleItem(req.getName(), req.getDescription(), req.getReservePrice());
            int newItemId = auction.newAuction(req.getUserId(), saleItem);
            if (newItemId < 0) {
                resp.onError(Status.NOT_FOUND.withDescription("unknown user").asRuntimeException());
                return;
            }

            resp.onNext(NewAuctionReply.newBuilder().setItemId(newItemId).build());
            resp.onCompleted();
        } catch (Exception e) {
            resp.onError(unavailable(e));
        }
    }

    @Override
    public void bid(BidRequest req, StreamObserver<BidReply> resp) {
        try {
            boolean success = auction.bid(req.getUserId(), req.getItemId(), req.getPrice());
            resp.onNext(BidReply.newBuilder().setSuccess(success).build());
            resp.onCompleted();
        } catch (Exception e) {
            resp.onError(unavailable(e));
        }
    }

    @Override
    public void listItems(Empty req, StreamObserver<ListReply> resp) {
        try {
            server.AuctionItem[] rmiItems = auction.listItems();
            ListReply.Builder replyBuilder = ListReply.newBuilder();

            // Convert each RMI AuctionItem into its gRPC Item equivalent.
            for (server.AuctionItem rmiItem : rmiItems) {
                replyBuilder.addItems(toGrpcItem(rmiItem));
            }

            resp.onNext(replyBuilder.build());
            resp.onCompleted();
        } catch (Exception e) {
            resp.onError(unavailable(e));
        }
    }

    @Override
    public void getSpec(GetSpecRequest req, StreamObserver<Item> resp) {
        try {
            server.AuctionItem rmiItem = auction.getSpec(req.getItemId());

            // A missing item yields an Item with default (zero/empty) fields.
            Item grpcItem = (rmiItem == null) ? Item.newBuilder().build() : toGrpcItem(rmiItem);
            resp.onNext(grpcItem);
            resp.onCompleted();
        } catch (Exception e) {
            resp.onError(unavailable(e));
        }
    }

    @Override
    public void closeAuction(CloseRequest req, StreamObserver<AuctionResult> resp) {
        try {
            server.AuctionResult rmiResult = auction.closeAuction(req.getUserId(), req.getItemId());

            // A null result (wrong owner, or already closed) maps to a zeroed reply.
            AuctionResult.Builder builder = AuctionResult.newBuilder();
            if (rmiResult != null) {
                builder.setItemId(rmiResult.itemID)
                       .setWinningUser(rmiResult.winningUser)
                       .setPrice(rmiResult.price);
            }

            resp.onNext(builder.build());
            resp.onCompleted();
        } catch (Exception e) {
            resp.onError(unavailable(e));
        }
    }

    /** Maps an RMI {@link server.AuctionItem} onto the generated gRPC {@link Item}. */
    private static Item toGrpcItem(server.AuctionItem rmiItem) {
        return Item.newBuilder()
                .setItemId(rmiItem.itemID)
                .setName(rmiItem.name)
                .setDescription(rmiItem.description)
                .setReservePrice(rmiItem.reservePrice)
                .setHighestBid(rmiItem.highestBid)
                .build();
    }
}
