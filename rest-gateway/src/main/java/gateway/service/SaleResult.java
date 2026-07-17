package gateway.service;

// Outcome of closing an auction. winningUserId is 0 when the reserve was not
// met, so the item went unsold.
public record SaleResult(int itemId, int winningUserId, int price) {
    public boolean sold() {
        return winningUserId > 0;
    }
}
