package server;

import java.io.Serializable;

/**
 * Details supplied by a seller when listing a new item. The server turns this
 * into an {@link AuctionItem} once it has assigned an ID.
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
