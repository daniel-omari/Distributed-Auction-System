package server;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Core auction logic, exposed as an RMI remote object.
 *
 * The front-end never talks to this class directly over the network on behalf of
 * a single thread, so every public method is {@code synchronized} to keep the
 * shared maps consistent under concurrent client calls.
 */
public class AuctionImpl extends UnicastRemoteObject implements Auction {

    // Hand out unique, monotonically increasing IDs for users and items.
    private final AtomicInteger userIDCounter = new AtomicInteger(0);
    private final AtomicInteger itemIDCounter = new AtomicInteger(0);

    // userID -> registered email
    private final Map<Integer, String> registeredUsers = new HashMap<>();

    // itemID -> item details (including the current highest bid)
    private final Map<Integer, AuctionItem> activeItems = new HashMap<>();

    // itemID -> userID of the auction's creator (only they may close it)
    private final Map<Integer, Integer> itemOwners = new HashMap<>();

    // itemID -> userID of the current highest bidder
    private final Map<Integer, Integer> highestBidders = new HashMap<>();

    public AuctionImpl() throws RemoteException {
        super();
    }

    @Override
    public synchronized int register(String email) {
        int newID = userIDCounter.incrementAndGet();
        registeredUsers.put(newID, email);
        return newID;
    }

    @Override
    public synchronized int newAuction(int userID, AuctionSaleItem item) {
        // Only registered users can open an auction.
        if (!registeredUsers.containsKey(userID)) {
            return -1;
        }

        int itemID = itemIDCounter.incrementAndGet();
        AuctionItem auctionItem = new AuctionItem(itemID, item.name, item.description, item.reservePrice);

        activeItems.put(itemID, auctionItem);
        itemOwners.put(itemID, userID);
        return itemID;
    }

    @Override
    public synchronized AuctionItem getSpec(int itemID) {
        // Returns null automatically if the item doesn't exist.
        return activeItems.get(itemID);
    }

    @Override
    public synchronized AuctionItem[] listItems() {
        // Closed auctions are removed from activeItems, so this only returns live ones.
        Collection<AuctionItem> items = activeItems.values();
        return items.toArray(new AuctionItem[0]);
    }

    @Override
    public synchronized boolean bid(int userID, int itemID, int price) {
        // Reject bids from unknown users or on items that aren't live.
        if (!registeredUsers.containsKey(userID) || !activeItems.containsKey(itemID)) {
            return false;
        }

        AuctionItem item = activeItems.get(itemID);

        // A bid only stands if it beats the current high bid and clears the reserve.
        if (price > item.highestBid && price >= item.reservePrice) {
            item.highestBid = price;
            highestBidders.put(itemID, userID);
            return true;
        }

        return false;
    }

    @Override
    public synchronized AuctionResult closeAuction(int userID, int itemID) {
        // Nothing to close if the item isn't live.
        if (!activeItems.containsKey(itemID)) {
            return null;
        }

        // Only the user who created the auction is allowed to close it.
        Integer owner = itemOwners.get(itemID);
        if (owner == null || owner != userID) {
            return null;
        }

        // Take the item out of circulation and clear its bookkeeping.
        AuctionItem item = activeItems.remove(itemID);
        itemOwners.remove(itemID);
        Integer topBidder = highestBidders.remove(itemID);

        // If nobody bid, report winner 0 to signal "no winner".
        int winnerID = (topBidder == null) ? 0 : topBidder;

        return new AuctionResult(itemID, winnerID, item.highestBid);
    }
}
