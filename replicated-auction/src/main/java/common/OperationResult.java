package common;

import java.io.Serializable;

/**
 * The result of applying an {@link Operation}. A single type carries the outcome
 * of any operation, so only the fields relevant to that operation are populated
 * (the rest stay null). Build instances with the static factory methods:
 *
 *   reg(uid)        - REGISTER succeeded; carries the new userId.
 *   newA(item)      - NEW_AUCTION succeeded; carries the new itemId.
 *   bid(ok)         - BID was processed; bidOk says whether it was accepted.
 *   close(item,w,p) - CLOSE succeeded; carries the item, winner, and price.
 *   fail(msg)       - the operation was refused; ok=false and error holds the reason.
 *   retry(msg)      - the cluster couldn't run it right now; the same operation can be sent again.
 */
public class OperationResult implements Serializable {
    public final boolean ok;
    public final boolean retry;
    public final String error;
    public final Integer userId;
    public final Integer itemId;
    public final Boolean bidOk;
    public final Integer closeItem;
    public final Integer closeWinner;
    public final Integer closePrice;

    private OperationResult(boolean ok, boolean retry, String error, Integer userId, Integer itemId, Boolean bidOk,
                            Integer closeItem, Integer closeWinner, Integer closePrice) {
        this.ok = ok;
        this.retry = retry;
        this.error = error;
        this.userId = userId;
        this.itemId = itemId;
        this.bidOk = bidOk;
        this.closeItem = closeItem;
        this.closeWinner = closeWinner;
        this.closePrice = closePrice;
    }

    public static OperationResult reg(int uid) {
        return new OperationResult(true, false, null, uid, null, null, null, null, null);
    }

    public static OperationResult newA(int item) {
        return new OperationResult(true, false, null, null, item, null, null, null, null);
    }

    public static OperationResult bid(boolean ok) {
        return new OperationResult(true, false, null, null, null, ok, null, null, null);
    }

    public static OperationResult close(int item, int winner, int price) {
        return new OperationResult(true, false, null, null, null, null, item, winner, price);
    }

    public static OperationResult fail(String msg) {
        return new OperationResult(false, false, msg, null, null, null, null, null, null);
    }

    public static OperationResult retry(String msg) {
        return new OperationResult(false, true, msg, null, null, null, null, null, null);
    }
}
