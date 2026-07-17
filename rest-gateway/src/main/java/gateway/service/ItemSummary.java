package gateway.service;

// A single auction item as reported by the cluster.
public record ItemSummary(int itemId, String name, String description,
                          int reservePrice, int highestBid) {
}
