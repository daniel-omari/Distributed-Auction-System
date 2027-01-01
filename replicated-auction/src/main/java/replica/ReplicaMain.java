package replica;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

/**
 * Entry point for a replica. Usage: {@code ReplicaMain <id>}.
 *
 * The replica binds itself into the RMI registry and registers with the front-end, which
 * has the leader send it the whole log. The first replica becomes the leader itself.
 */
public class ReplicaMain {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: ReplicaMain <id>");
            System.exit(1);
        }
        // A replica that hangs, rather than dies, shouldn't hold up the leader for long.
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "2000");
        String name = "replica" + Integer.parseInt(args[0]);

        ReplicaImpl replica = new ReplicaImpl(name);
        Registry reg = LocateRegistry.getRegistry();
        reg.rebind(name, replica);

        ((frontend.FrontEndAdmin) reg.lookup("FrontEnd")).registerReplica(name);
        System.out.println(name + " ready with " + replica.getLastCommittedSeqNo() + " operations");

        // Block forever so the JVM stays up and keeps serving remote calls.
        Thread.currentThread().join();
    }
}
