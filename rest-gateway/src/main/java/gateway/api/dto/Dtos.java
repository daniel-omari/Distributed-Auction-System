package gateway.api.dto;

import gateway.audit.AuditEntry;
import gateway.service.ItemSummary;
import gateway.service.SaleResult;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.time.Instant;

// Request/response records for the JSON API, with bean-validation rules on the
// inputs. Primitive int fields default to 0 when absent, so @Positive doubles
// as a "required" check for the ids and prices.
public final class Dtos {

    private Dtos() {
    }

    // ---- requests ----

    public record RegisterUserRequest(@NotBlank @Email String email) {
    }

    public record CreateAuctionRequest(@Positive int userId,
                                       @NotBlank String name,
                                       String description,
                                       @PositiveOrZero int reservePrice) {
    }

    public record PlaceBidRequest(@Positive int userId, @Positive int price) {
    }

    public record CloseAuctionRequest(@Positive int userId) {
    }

    // ---- responses ----

    public record UserResponse(int userId) {
    }

    public record ItemCreatedResponse(int itemId) {
    }

    public record BidResponse(boolean accepted) {
    }

    public record ItemResponse(int itemId, String name, String description,
                               int reservePrice, int highestBid) {
        public static ItemResponse from(ItemSummary s) {
            return new ItemResponse(s.itemId(), s.name(), s.description(),
                    s.reservePrice(), s.highestBid());
        }
    }

    public record CloseAuctionResponse(int itemId, int winningUserId, int price, boolean sold) {
        public static CloseAuctionResponse from(SaleResult r) {
            return new CloseAuctionResponse(r.itemId(), r.winningUserId(), r.price(), r.sold());
        }
    }

    public record AuditEntryResponse(long id, Instant timestamp, String action,
                                     Integer userId, Integer itemId, String detail) {
        public static AuditEntryResponse from(AuditEntry e) {
            return new AuditEntryResponse(e.getId(), e.getTimestamp(), e.getAction(),
                    e.getUserId(), e.getItemId(), e.getDetail());
        }
    }
}
