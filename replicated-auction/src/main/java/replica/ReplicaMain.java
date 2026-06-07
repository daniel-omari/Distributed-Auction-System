package replica;

import common.*;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.List;

/**
 * Entry point for a replica. Usage: {@code ReplicaMain <id>}.
 *
 * On startup a replica binds itself into the RMI registry, catches up with the
 * current leader's committed log (so it doesn't come up with stale state), and
 * then registers with the front-end, which tracks membership and appoints the
 * first replica as the sequencer.
 */
public class ReplicaMain {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: ReplicaMain <id>");
            System.exit(1);
        }
        int id = Integer.parseInt(args[0]);
        String name = "replica" + id;

        // Bind this replica into the RMI registry under its name.
        ReplicatedAuction r = new ReplicaImpl(id, name);
        Registry reg = LocateRegistry.getRegistry();
        reg.rebind(name, r);
        System.out.println("Replica " + id + " bound as " + name);

        try {
            frontend.FrontEndAdmin fe = (frontend.FrontEndAdmin) reg.lookup("FrontEnd");
            String leaderName = fe.getCurrentSequencerName();

            // If a leader already exists, replay its committed log so we start up in sync.
            if (leaderName != null && !leaderName.equals(name)) {
                System.out.println("Syncing with leader: " + leaderName);
                try {
                    ReplicatedAuction leader = (ReplicatedAuction) reg.lookup(leaderName);
                    List<LogEntry> entries = leader.getEntriesAfter(-1);
                    for (LogEntry e : entries) {
                        r.propose(e.seqNo, e.op);
                        r.commitUpTo(e.seqNo);
                    }
                    System.out.println("Synced " + entries.size() + " entries with leader.");
                } catch (Exception e) {
                    System.out.println("Failed to sync with leader: " + e.getMessage());
                }
            } else {
                System.out.println("No other leader found. I am the first or the leader.");
            }

            // Announce ourselves to the front-end so we join the membership list.
            fe.registerReplica(id, name);
            System.out.println("Registered with FrontEnd.");
        } catch (Exception e) {
            System.err.println("Initialization failed: " + e.getMessage());
            e.printStackTrace();
        }

        // Block forever so the JVM stays up and keeps serving remote calls.
        System.out.println("Replica " + id + " ready and waiting...");
        Object lock = new Object();
        synchronized (lock) {
            lock.wait();
        }
    }
}
