package server;

import java.io.Serializable;

/**
 * A live auction item. Everything except the running {@code highestBid} is fixed
 * once the auction is created. Serializable so it can be returned over RMI.
 */
public class AuctionItem implements Serializable {
    public final int itemID;
    public final String name;
    public final String description;
    public final int reservePrice;
    public int highestBid;

    public AuctionItem(int id, String name, String description, int reservePrice) {
        this.itemID = id;
        this.name = name;
        this.description = description;
        this.reservePrice = reservePrice;
        this.highestBid = 0;
    }
}
