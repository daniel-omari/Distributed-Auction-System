package gateway.service;

// The cluster refused to close the auction (caller is not the seller, or the
// auction is already closed). Mapped to 409 Conflict.
public class CloseRefusedException extends RuntimeException {
    public CloseRefusedException(int itemId) {
        super("Close refused for item " + itemId + ": not the seller, or already closed");
    }
}
