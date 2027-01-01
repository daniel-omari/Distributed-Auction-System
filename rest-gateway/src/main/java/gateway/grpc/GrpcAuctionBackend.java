package gateway.grpc;

import frontend.AuctionServiceGrpc;
import frontend.BidRequest;
import frontend.CloseRequest;
import frontend.Empty;
import frontend.GetSpecRequest;
import frontend.Item;
import frontend.NewAuctionRequest;
import frontend.RegisterRequest;
import gateway.service.AuctionBackend;
import gateway.service.ItemSummary;
import gateway.service.SaleResult;
import gateway.service.UnknownUserException;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

// gRPC implementation of the AuctionBackend port. Every gRPC failure becomes a
// gateway exception, so the layers above never need to know which protocol the
// cluster speaks. Each call has a deadline, so a cluster that hangs can't tie up
// the gateway's request threads.
@Component
public class GrpcAuctionBackend implements AuctionBackend {

    private final AuctionServiceGrpc.AuctionServiceBlockingStub stub;
    private final Duration timeout;

    public GrpcAuctionBackend(AuctionServiceGrpc.AuctionServiceBlockingStub stub,
                              @Value("${auction.grpc.timeout}") Duration timeout) {
        this.stub = stub;
        this.timeout = timeout;
    }

    @Override
    public int register(String email) {
        return call(() -> stub().register(
                RegisterRequest.newBuilder().setEmail(email).build()).getUserId());
    }

    @Override
    public int createAuction(int userId, String name, String description, int reservePrice) {
        return call(() -> stub().newAuction(NewAuctionRequest.newBuilder()
                .setUserId(userId)
                .setName(name)
                .setDescription(description)
                .setReservePrice(reservePrice)
                .build()).getItemId());
    }

    @Override
    public boolean placeBid(int userId, int itemId, int price) {
        return call(() -> stub().bid(BidRequest.newBuilder()
                .setUserId(userId)
                .setItemId(itemId)
                .setPrice(price)
                .build()).getSuccess());
    }

    @Override
    public List<ItemSummary> listItems() {
        return call(() -> stub().listItems(Empty.getDefaultInstance()).getItemsList().stream()
                .map(GrpcAuctionBackend::toSummary)
                .toList());
    }

    @Override
    public Optional<ItemSummary> getItem(int itemId) {
        // The front-end answers a missing item with a default (all-zero) Item;
        // item ids start at 1, so itemId == 0 reliably means "not found".
        return call(() -> {
            Item item = stub().getSpec(GetSpecRequest.newBuilder().setItemId(itemId).build());
            return item.getItemId() == 0 ? Optional.empty() : Optional.of(toSummary(item));
        });
    }

    @Override
    public Optional<SaleResult> closeAuction(int userId, int itemId) {
        // A refused close (not the seller, or already closed) comes back as a
        // zeroed AuctionResult; map that to empty so the service can say 409.
        return call(() -> {
            var result = stub().closeAuction(CloseRequest.newBuilder()
                    .setUserId(userId)
                    .setItemId(itemId)
                    .build());
            return result.getItemId() == 0
                    ? Optional.empty()
                    : Optional.of(new SaleResult(result.getItemId(), result.getWinningUser(), result.getPrice()));
        });
    }

    private static ItemSummary toSummary(Item item) {
        return new ItemSummary(item.getItemId(), item.getName(), item.getDescription(),
                item.getReservePrice(), item.getHighestBid());
    }

    private AuctionServiceGrpc.AuctionServiceBlockingStub stub() {
        return stub.withDeadlineAfter(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    // Single place where gRPC errors become a gateway-level exception.
    private <T> T call(java.util.function.Supplier<T> rpc) {
        try {
            return rpc.get();
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                throw new UnknownUserException();
            }
            throw new BackendUnavailableException(
                    "Auction cluster unreachable: " + e.getStatus().getCode(), e);
        }
    }
}
