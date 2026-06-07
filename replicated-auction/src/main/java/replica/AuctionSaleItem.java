package replica;

import java.io.Serializable;

/**
 * Details for a new item, reconstructed inside a replica when it applies a
 * NEW_AUCTION operation. The replica assigns the item ID itself.
 */
public class AuctionSaleItem implements Serializable {
    public final String name;
    public final String description;
    public final int reservePrice;

    public AuctionSaleItem(String name, String description, int reservePrice) {
        this.name = name;
        this.description = description;
        this.reservePrice = reservePrice;
    }
}
