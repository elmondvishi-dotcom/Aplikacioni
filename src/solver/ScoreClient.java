package solver;

import common.Log;
import common.ScoreService;
import common.ServiceNames;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.Map;

/**
 * RMI client for the Score Service. The remote stub is looked up lazily and
 * looked up again after a failure (e.g. the Score Service was restarted).
 */
final class ScoreClient {

    private final String host;
    private final int port;
    private ScoreService stub;

    ScoreClient(String host, int port) {
        this.host = host;
        this.port = port;
    }

    boolean isConfigured() { return host != null; }

    String address() { return host + ":" + port; }

    Map<String, Integer> getScoreboard() throws RemoteException, NotBoundException {
        try {
            return stub().getScoreboard();
        } catch (RemoteException | NotBoundException e) {
            reset();
            throw e;
        }
    }

    int getPlayerScore(String player) throws RemoteException, NotBoundException {
        try {
            return stub().getPlayerScore(player);
        } catch (RemoteException | NotBoundException e) {
            reset();
            throw e;
        }
    }

    private synchronized ScoreService stub() throws RemoteException, NotBoundException {
        if (stub == null) {
            Registry registry = LocateRegistry.getRegistry(host, port);
            stub = (ScoreService) registry.lookup(ServiceNames.RMI_BINDING);
            Log.info("RMI: found remote object '" + ServiceNames.RMI_BINDING + "' in registry " + host + ":" + port);
        }
        return stub;
    }

    private synchronized void reset() {
        stub = null;
    }
}
