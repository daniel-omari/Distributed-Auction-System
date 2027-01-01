package common;

import java.io.Serializable;
import java.util.UUID;

/**
 * A single state-mutating request (register, new auction, bid, or close) packaged
 * as one serializable object. The front-end builds these from incoming gRPC calls
 * and hands them to the leader, which replicates and applies them in order.
 *
 * Not every field is meaningful for every type - the static factory methods set
 * only the fields each operation needs and leave the rest at their defaults.
 *
 * The id stays the same when the front-end retries an operation after a leader crash, so
 * the replicas can tell a retry from a new request and never apply it twice.
 */
public class Operation implements Serializable {
    public enum Type { REGISTER, NEW_AUCTION, BID, CLOSE, NEW_LEADER }

    public final UUID id = UUID.randomUUID();
    public final Type type;
    public final int userId;
    public final String email;        // REGISTER
    public final String name;         // NEW_AUCTION
    public final String description;  // NEW_AUCTION
    public final int reservePrice;    // NEW_AUCTION
    public final int itemId;          // BID, CLOSE
    public final int price;           // BID

    private Operation(Type type, int userId, String email, String name, String description,
                      int reservePrice, int itemId, int price) {
        this.type = type;
        this.userId = userId;
        this.email = email;
        this.name = name;
        this.description = description;
        this.reservePrice = reservePrice;
        this.itemId = itemId;
        this.price = price;
    }

    public static Operation register(String email) {
        return new Operation(Type.REGISTER, 0, email, null, null, 0, 0, 0);
    }

    public static Operation newAuction(int userId, String name, String description, int reservePrice) {
        return new Operation(Type.NEW_AUCTION, userId, null, name, description, reservePrice, 0, 0);
    }

    public static Operation bid(int userId, int itemId, int price) {
        return new Operation(Type.BID, userId, null, null, null, 0, itemId, price);
    }

    public static Operation close(int userId, int itemId) {
        return new Operation(Type.CLOSE, userId, null, null, null, 0, itemId, 0);
    }

    /** Changes nothing. A new leader commits one to settle whatever its predecessor left unfinished. */
    public static Operation newLeader() {
        return new Operation(Type.NEW_LEADER, 0, null, null, null, 0, 0, 0);
    }
}
