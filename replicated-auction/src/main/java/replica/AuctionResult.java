package replica;

import java.io.Serializable;

/**
 * Outcome of closing an auction. A {@code winningUser} of 0 means the item
 * received no qualifying bids.
 */
public class AuctionResult implements Serializable {
    public final int itemID;
    public final int winningUser;
    public final int price;

    public AuctionResult(int itemID, int winningUser, int price) {
        this.itemID = itemID;
        this.winningUser = winningUser;
        this.price = price;
    }
}
