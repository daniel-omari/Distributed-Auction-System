package replica;

import common.*;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

import java.util.List;

public class ReplicaMain {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: ReplicaMain <id>");
            System.exit(1);
        }
        int id = Integer.parseInt(args[0]);
        String name = "replica" + id;

        // Register the replica with rmiregistry
        ReplicatedAuction r = new ReplicaImpl(id, name);
        Registry reg = LocateRegistry.getRegistry();
        reg.rebind(name, r);
        System.out.println("Replica " + id + " bound as " + name);
        
        //TODO (suggested high-level steps):
        //NOTE: you may skip steps 1--3 and only do step 4 in which case criterion 2.3 will not be satisfied
        // Step 1: Ask the front-end to find out who the current sequencer (leader) is. If the answer is null (no leader), then register with the front-end (registerReplica)
        try {
            frontend.FrontEndAdmin fe = (frontend.FrontEndAdmin) reg.lookup("FrontEnd");
            String leaderName = fe.getCurrentSequencerName();

            // Step 2: Retrieve any missing committed log entries from the leader
            if (leaderName != null && leaderName.equals(name) == false) {
                System.out.println("Syncing with leader: " + leaderName);

                try {
                    ReplicatedAuction leader = (ReplicatedAuction) reg.lookup(leaderName);

                    List<LogEntry> entries = leader.getEntriesAfter(-1);

                    // Step 3: Locally execute any new committed (previously missing) operations that were added to the log in the previous step
                    for (LogEntry e : entries) {
                        r.propose(e.seqNo, e.op); // add to log
                        r.commitUpTo(e.seqNo);
                    }

                    System.out.println("Synced " + entries.size() + " entries with leader.");
                }
                catch (Exception e) {
                    System.out.println("Failed to sync with leader: " + e.getMessage());
                }
            }
            else {
                System.out.println("No other leader found. I am the first or the leader.");
            }

            // Step 4: Now that the replica is ready to serve requests, register with the front-end (front-end maintains replica membership) 
            fe.registerReplica(id, name);
            System.out.println("Registered with FrontEnd.");
        }
        catch (Exception e) {
            System.err.println("Initialization failed: " + e.getMessage());
            e.printStackTrace();
        }

        // Keep JVM alive
        System.out.println("Replica " + id + " ready and waiting...");
        Object lock = new Object();
        synchronized (lock) {
            lock.wait();
        }
    }
}
