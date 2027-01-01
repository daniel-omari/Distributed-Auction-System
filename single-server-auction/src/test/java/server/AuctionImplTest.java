package server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuctionImplTest {

    private AuctionImpl auction;
    private int seller, bidder, item;

    @BeforeEach
    void openAnAuction() throws Exception {
        auction = new AuctionImpl();
        seller = auction.register("seller@example.com");
        bidder = auction.register("bidder@example.com");
        item = auction.newAuction(seller, new AuctionSaleItem("Lamp", "Brass", 10));
    }

    @AfterEach
    void unexport() throws Exception {
        UnicastRemoteObject.unexportObject(auction, true);
    }

    @Test
    void onlyRegisteredUsersCanSellOrBid() {
        assertEquals(-1, auction.newAuction(99, new AuctionSaleItem("Lamp", "Brass", 10)));
        assertFalse(auction.bid(99, item, 50));
    }

    @Test
    void aBidMustMeetTheReserveAndBeatTheHighestBid() {
        assertFalse(auction.bid(bidder, item, 9));
        assertTrue(auction.bid(bidder, item, 10));
        assertFalse(auction.bid(bidder, item, 10));
        assertTrue(auction.bid(bidder, item, 11));
        assertFalse(auction.bid(bidder, 404, 50));
    }

    @Test
    void onlyTheSellerCanCloseAndOnlyOnce() {
        auction.bid(bidder, item, 25);
        assertNull(auction.closeAuction(bidder, item));

        AuctionResult result = auction.closeAuction(seller, item);
        assertEquals(bidder, result.winningUser);
        assertEquals(25, result.price);
        assertNull(auction.closeAuction(seller, item));
        assertEquals(0, auction.listItems().length);
    }

    @Test
    void anAuctionWithoutBidsHasNoWinner() {
        AuctionResult result = auction.closeAuction(seller, item);
        assertEquals(0, result.winningUser);
        assertEquals(0, result.price);
    }

    @Test
    void concurrentBidsAreAcceptedInRisingOrderOnly() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Callable<Boolean>> bids = new ArrayList<>();
        for (int n = 0; n < 1000; n++) {
            int price = 10 + n / 4;     // four bidders offer every price, and only one can have it
            bids.add(() -> auction.bid(bidder, item, price));
        }
        int accepted = 0;
        for (Future<Boolean> f : pool.invokeAll(bids)) if (f.get()) accepted++;
        pool.shutdown();

        assertTrue(accepted <= 250);
        assertEquals(259, auction.getSpec(item).highestBid);
    }
}
