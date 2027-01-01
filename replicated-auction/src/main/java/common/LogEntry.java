package common;

import java.io.Serializable;

/**
 * One slot in a replica's replicated log: an operation, the sequence number its leader
 * gave it, and the term that leader was elected in. Two logs that hold the same term at
 * the same sequence number hold the same operations up to that point.
 */
public record LogEntry(long seqNo, long term, Operation op) implements Serializable {
}
