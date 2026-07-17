package gateway.service;

import java.util.List;
import java.util.Optional;

// Port towards the auction cluster. The service layer depends only on this
// interface; the gRPC details live in one adapter (gateway.grpc), which keeps
// the service unit-testable and the transport swappable.
public interface AuctionBackend {

    int register(String email);

    int createAuction(int userId, String name, String description, int reservePrice);

    boolean placeBid(int userId, int itemId, int price);

    List<ItemSummary> listItems();

    Optional<ItemSummary> getItem(int itemId);

    /** Empty when the cluster refused the close (wrong owner or already closed). */
    Optional<SaleResult> closeAuction(int userId, int itemId);
}
