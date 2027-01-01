package replica;

import java.rmi.Remote;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RemoteObject;

/** One RMI registry for the whole test run. */
public final class TestRegistry {
    private static final Registry REGISTRY = create();

    private TestRegistry() {
    }

    private static Registry create() {
        try {
            return LocateRegistry.createRegistry(Registry.REGISTRY_PORT);
        } catch (Exception e) {
            throw new IllegalStateException("Port 1099 must be free", e);
        }
    }

    /** Binds the stub, as a real process would, so the name outlives the replica. */
    public static void bind(String name, Remote replica) throws Exception {
        REGISTRY.rebind(name, RemoteObject.toStub(replica));
    }

    public static void unbind(String name) throws Exception {
        REGISTRY.unbind(name);
    }
}
