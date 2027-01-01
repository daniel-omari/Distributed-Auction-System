package gateway.api;

import gateway.api.dto.Dtos.AuditEntryResponse;
import gateway.api.dto.Dtos.BidResponse;
import gateway.api.dto.Dtos.CloseAuctionRequest;
import gateway.api.dto.Dtos.CloseAuctionResponse;
import gateway.api.dto.Dtos.CreateAuctionRequest;
import gateway.api.dto.Dtos.ItemCreatedResponse;
import gateway.api.dto.Dtos.ItemResponse;
import gateway.api.dto.Dtos.PlaceBidRequest;
import gateway.api.dto.Dtos.RegisterUserRequest;
import gateway.api.dto.Dtos.UserResponse;
import gateway.service.AuctionGatewayService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

// The JSON/HTTP surface of the auction: thin controllers that validate input,
// delegate to the service, and map results onto response DTOs and status codes.
@RestController
@RequestMapping("/api")
public class AuctionController {

    private final AuctionGatewayService service;
    private final byte[] auditKey;

    public AuctionController(AuctionGatewayService service, @Value("${auction.audit-key:}") String auditKey) {
        this.service = service;
        this.auditKey = auditKey.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse registerUser(@Valid @RequestBody RegisterUserRequest request) {
        return new UserResponse(service.registerUser(request.email()));
    }

    @GetMapping("/items")
    public List<ItemResponse> listItems() {
        return service.listItems().stream().map(ItemResponse::from).toList();
    }

    @GetMapping("/items/{itemId}")
    public ItemResponse getItem(@PathVariable int itemId) {
        return ItemResponse.from(service.getItem(itemId));
    }

    @PostMapping("/items")
    @ResponseStatus(HttpStatus.CREATED)
    public ItemCreatedResponse createAuction(@Valid @RequestBody CreateAuctionRequest request) {
        int itemId = service.createAuction(request.userId(), request.name(),
                request.description() == null ? "" : request.description(),
                request.reservePrice());
        return new ItemCreatedResponse(itemId);
    }

    @PostMapping("/items/{itemId}/bids")
    public BidResponse placeBid(@PathVariable int itemId,
                                @Valid @RequestBody PlaceBidRequest request) {
        return new BidResponse(service.placeBid(itemId, request.userId(), request.price()));
    }

    @PostMapping("/items/{itemId}/close")
    public CloseAuctionResponse closeAuction(@PathVariable int itemId,
                                             @Valid @RequestBody CloseAuctionRequest request) {
        return CloseAuctionResponse.from(service.closeAuction(itemId, request.userId()));
    }

    // The audit log holds email addresses and everyone's bids, so reading it takes the
    // key from auction.audit-key. Without a configured key it stays closed.
    @GetMapping("/audit")
    public List<AuditEntryResponse> recentAudit(
            @RequestHeader(name = "X-Audit-Key", required = false) String key) {
        if (auditKey.length == 0 || key == null
                || !MessageDigest.isEqual(auditKey, key.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Send the audit key as X-Audit-Key");
        }
        return service.recentAudit().stream().map(AuditEntryResponse::from).toList();
    }
}
