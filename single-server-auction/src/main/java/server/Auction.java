package server;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * RMI contract for the auction server. The gRPC front-end looks this up in the
 * registry and calls these methods; every operation can throw {@link RemoteException}
 * because the call may cross a process boundary.
 */
public interface Auction extends Remote {
    int register(String email) throws RemoteException;
    AuctionItem getSpec(int itemID) throws RemoteException;
    int newAuction(int userID, AuctionSaleItem item) throws RemoteException;
    AuctionItem[] listItems() throws RemoteException;
    AuctionResult closeAuction(int userID, int itemID) throws RemoteException;
    boolean bid(int userID, int itemID, int price) throws RemoteException;
}
