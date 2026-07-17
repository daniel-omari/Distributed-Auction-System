package gateway.service;

// Requested item id does not exist in the cluster. Mapped to 404.
public class ItemNotFoundException extends RuntimeException {
    public ItemNotFoundException(int itemId) {
        super("No auction item with id " + itemId);
    }
}
