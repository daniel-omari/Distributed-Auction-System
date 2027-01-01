package replica;

import java.io.Serializable;

/**
 * A replica's answer in an election: whether it accepts the new term, and how far its log
 * reaches. The front-end picks the most complete log among a majority.
 */
public record Vote(boolean granted, long term, long lastTerm, long lastSeq) implements Serializable {
}
