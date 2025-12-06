package server;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class AuctionImpl extends UnicastRemoteObject implements Auction {
    // TODO declare (thread-safe) state variables to keep track of users,items,auction owners, etc.

    // Atomic counters for unique IDs
    private AtomicInteger userIDCounter;
    private AtomicInteger itemIDCounter;

    // Storing system state
    // "UserID, Email"
    private Map<Integer, String> registeredUsers;
        
    // "ItemID, AuctionItem" store item details and current price
    private Map<Integer, AuctionItem> activeItems;

    // "ItemID, userID" store who created the auction (who owns it)
    private Map<Integer, Integer> itemOwners;

    // "ItemID, UserID" store current highest bidder
    private Map<Integer, Integer> highestBidders;

    public AuctionImpl() throws RemoteException { 
        super();
        // TODO: initialise state variables
        this.userIDCounter = new AtomicInteger(0);
        this.itemIDCounter = new AtomicInteger(0);
        this.registeredUsers = new HashMap<>();
        this.activeItems = new HashMap<>();
        this.itemOwners = new HashMap<>();
        this.highestBidders = new HashMap<>();
    }

    @Override
    public synchronized int register(String email) {
        // - Allocate a new userID
        int newID = userIDCounter.incrementAndGet();

        // - Record mapping userID -> email
        registeredUsers.put(newID, email);

        // - Return the new userID
        return newID;
    }

    @Override
    public synchronized int newAuction(int userID, AuctionSaleItem item) {
        // TODO:
        
        // - If userID not registered, return -1 
        if (registeredUsers.containsKey(userID) == false) {
            return -1;
        }

        // - Create a new itemID 
        int itemID = itemIDCounter.incrementAndGet();

        // - Store AuctionItem with initial highestBid = 0
        AuctionItem auctionItem = new AuctionItem(itemID, item.name, item.description, item.reservePrice);
        auctionItem.highestBid = 0;

        activeItems.put(itemID, auctionItem);
        
        // - Record itemOwner[itemID] = userID
        itemOwners.put(itemID, userID);

        // - Return itemID
        return itemID;
    }

    @Override
    public synchronized AuctionItem getSpec(int itemID) {
        // TODO:
        // - Return the AuctionItem for itemID, or null if not found
        if (activeItems.containsKey(itemID)) {
            return activeItems.get(itemID);
        }
        else {
            return null;
        }
    }

    @Override
    public synchronized AuctionItem[] listItems() {
        // TODO:
        // - Return all currently active items (do not return items from closed auctions).
        Collection<AuctionItem> items = activeItems.values();
        AuctionItem[] array = items.toArray(new AuctionItem[items.size()]);
        return array;
    }

    @Override
    public synchronized boolean bid(int userID, int itemID, int price) {
        // TODO:
        // - If item missing OR user unknown OR item already closed -> return false.
        
        // check if user exists
        if (registeredUsers.containsKey(userID) == false) {
            return false;
        }

        // check if the item exists
        if (activeItems.containsKey(itemID) == false) {
            return false;
        }

        // get the auction item
        AuctionItem item = activeItems.get(itemID);

        // - If price > current highestBid AND price >= reservePrice:
        //     - Update highestBid and return true.

        if (price > item.highestBid && price >= item.reservePrice) {
            
            item.highestBid = price;
            highestBidders.put(itemID, userID);
            return true;
        }

        // - Otherwise, return false to indicate unsuccessful bid.
        return false;
    }

    @Override
    public synchronized AuctionResult closeAuction(int userID, int itemID) {
        // TODO:
        
        // - Look up item; if missing, return null.
        if (activeItems.containsKey(itemID) == false) {
        return null;
        }

        // - Check owner: only creator can close; if not owner, return null.
        if (itemOwners.get(itemID) != userID) {
            return null;
        }

        // - Mark item as closed (add to closedItems) and remove from active items map.
        AuctionItem item = activeItems.remove(itemID); // remove it from itemOwners

        itemOwners.remove(itemID); // find winner

        highestBidders.remove(itemID); // remove winner info

        // if no one bid, winner defaults to 0
        int winnerID = 0;
        if (highestBidders.get(itemID) != null) {
            winnerID = winner;
        }

        // - Return AuctionResult(itemID, winningUser=userID, price=highestBid).
        AuctionResult result = new AuctionResult(itemID, winnerID, item.highestBid);
        return result;
    }
}
