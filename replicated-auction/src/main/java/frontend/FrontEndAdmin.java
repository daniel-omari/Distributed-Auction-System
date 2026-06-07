package frontend;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * RMI-facing side of the front-end. Replicas use this to discover the current
 * sequencer and to register themselves into the membership list.
 */
public interface FrontEndAdmin extends Remote {
    String getCurrentSequencerName() throws RemoteException;
    void registerReplica(int id, String rmiName) throws RemoteException;
}
