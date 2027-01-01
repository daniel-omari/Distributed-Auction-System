package frontend;

import java.rmi.Remote;
import java.rmi.RemoteException;

/** RMI-facing side of the front-end, which replicas use to join the cluster. */
public interface FrontEndAdmin extends Remote {
    void registerReplica(String rmiName) throws RemoteException;
}
