package common;

import java.io.Serializable;

/**
 * One slot in a replica's replicated log: an operation tagged with the sequence
 * number the sequencer assigned it. {@code committed} flips to true once the entry
 * has been applied to the state machine.
 */
public class LogEntry implements Serializable {
    public final long seqNo;
    public final Operation op;
    public boolean committed;

    public LogEntry(long seqNo, Operation op) {
        this.seqNo = seqNo;
        this.op = op;
        this.committed = false;
    }
}
