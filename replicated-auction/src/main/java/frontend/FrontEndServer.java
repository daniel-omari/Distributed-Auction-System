package frontend;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;

/**
 * Boots the front-end, which wears two hats: it's an RMI object bound as
 * "FrontEnd" (so replicas can find it) and a gRPC server on port 50055 (so
 * clients can reach the auction). Both are backed by the same {@link FrontEndImpl}.
 */
public class FrontEndServer {
    public static void main(String[] args) throws Exception {
        // Longer than a leader needs to give up on two replicas that hang.
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "15000");
        FrontEndImpl svc = new FrontEndImpl();
        Registry reg = LocateRegistry.getRegistry();

        FrontEndAdmin stub = (FrontEndAdmin) UnicastRemoteObject.exportObject(svc, 0);
        reg.rebind("FrontEnd", stub);
        System.out.println("FrontEndAdmin bound as 'FrontEnd'");

        Server s = ServerBuilder.forPort(50055).addService(svc).build();
        s.start();
        System.out.println("FrontEnd started (RMI: FrontEnd, gRPC:50055)");
        s.awaitTermination();
    }
}
