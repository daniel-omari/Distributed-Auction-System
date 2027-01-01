package replica;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;
import common.*;

/**
 * RMI contract implemented by every replica. The front-end uses it to run client
 * operations and elections, and the leader uses it to replicate its log.
 */
public interface ReplicatedAuction extends Remote {
    // Runs a state-changing operation at the leader.
    OperationResult handleClientOperation(Operation op, List<String> members) throws RemoteException;

    // Leader to follower: entries that go after prevSeq, and how far the leader has committed.
    AppendResult append(long term, long prevSeq, long prevTerm, List<LogEntry> entries, long leaderCommit)
            throws RemoteException;

    // Front-end to leader: bring every member up to date. True if a majority answered.
    boolean sync(List<String> members) throws RemoteException;

    // The two steps of an election. A replica that has only just started has an empty log and
    // may not vote, except when the very first leader is chosen.
    Vote requestVote(long term, boolean firstElection) throws RemoteException;
    boolean lead(long term, List<String> members) throws RemoteException;

    long getLastCommittedSeqNo() throws RemoteException;

    // Read-only queries the front-end runs against the current leader.
    AuctionItem getSpec(int itemID) throws RemoteException;
    AuctionItem[] listItems() throws RemoteException;
}
