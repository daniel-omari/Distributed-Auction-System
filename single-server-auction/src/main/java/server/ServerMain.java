package server;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

/**
 * Entry point for the auction server. Creates the auction implementation, binds
 * it into the RMI registry as "AuctionServer", and then parks the main thread so
 * the JVM stays alive to serve remote calls.
 */
public class ServerMain {
    public static void main(String[] args) throws Exception {
        AuctionImpl server = new AuctionImpl();
        Registry reg = LocateRegistry.getRegistry();
        reg.rebind("AuctionServer", server);
        System.out.println("AuctionServer bound as 'AuctionServer'");
        Thread.currentThread().join();
    }
}
