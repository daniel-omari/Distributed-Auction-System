package gateway.service;

import gateway.audit.AuditEntry;
import gateway.audit.AuditRepository;
import org.springframework.stereotype.Service;

import java.util.List;

// Orchestrates gateway operations: talks to the cluster through the
// AuctionBackend port, decides the REST-level semantics (404 vs 409), and
// records every state-changing call in the audit log.
@Service
public class AuctionGatewayService {

    private final AuctionBackend backend;
    private final AuditRepository audit;

    public AuctionGatewayService(AuctionBackend backend, AuditRepository audit) {
        this.backend = backend;
        this.audit = audit;
    }

    public int registerUser(String email) {
        int userId = backend.register(email);
        audit.save(AuditEntry.of("REGISTER", userId, null, "email=" + email));
        return userId;
    }

    public int createAuction(int userId, String name, String description, int reservePrice) {
        int itemId = backend.createAuction(userId, name, description, reservePrice);
        audit.save(AuditEntry.of("CREATE", userId, itemId, "reserve=" + reservePrice));
        return itemId;
    }

    public List<ItemSummary> listItems() {
        return backend.listItems();
    }

    public ItemSummary getItem(int itemId) {
        return backend.getItem(itemId).orElseThrow(() -> new ItemNotFoundException(itemId));
    }

    // Checks existence first so a bid on a missing item is a clear 404 rather
    // than a silent "accepted: false". Costs one extra read; worth it for the
    // API semantics.
    public boolean placeBid(int itemId, int userId, int price) {
        requireItem(itemId);
        boolean accepted = backend.placeBid(userId, itemId, price);
        audit.save(AuditEntry.of("BID", userId, itemId,
                "price=" + price + " accepted=" + accepted));
        return accepted;
    }

    public SaleResult closeAuction(int itemId, int userId) {
        requireItem(itemId);
        SaleResult result = backend.closeAuction(userId, itemId)
                .orElseThrow(() -> new CloseRefusedException(itemId));
        audit.save(AuditEntry.of("CLOSE", userId, itemId,
                result.sold() ? "sold to user " + result.winningUserId() + " for " + result.price()
                              : "unsold (reserve not met)"));
        return result;
    }

    public List<AuditEntry> recentAudit() {
        return audit.findTop50ByOrderByIdDesc();
    }

    private void requireItem(int itemId) {
        if (backend.getItem(itemId).isEmpty()) {
            throw new ItemNotFoundException(itemId);
        }
    }
}
