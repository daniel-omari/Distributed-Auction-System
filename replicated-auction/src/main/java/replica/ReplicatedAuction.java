package replica;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;
import common.*;

/**
 * RMI contract implemented by every replica. The front-end uses it to drive
 * client operations and leader election, and replicas use it to talk to one
 * another during replication and recovery.
 */
public interface ReplicatedAuction extends Remote {
    // Entry point used by the front-end to run a state-mutating operation at the sequencer.
    OperationResult handleClientOperation(Operation op, List<String> memberList) throws RemoteException;

    // The two phases the sequencer runs on the other replicas.
    boolean propose(long seqNo, Operation op) throws RemoteException;
    boolean commitUpTo(long seqNo) throws RemoteException;

    // Lets a joining or recovering replica fetch committed entries it's missing.
    List<LogEntry> getEntriesAfter(long fromSeq) throws RemoteException;

    // Leader detection and promotion.
    long getLastCommittedSeqNo() throws RemoteException;
    boolean isSequencer() throws RemoteException;
    void setSequencer(boolean isLeader) throws RemoteException;

    // Read-only queries the front-end runs against the current sequencer.
    AuctionItem getSpec(int itemID) throws RemoteException;
    AuctionItem[] listItems() throws RemoteException;
}
