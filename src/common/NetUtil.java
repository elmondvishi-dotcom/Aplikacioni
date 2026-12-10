package common;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Helpers to find this laptop's real LAN IP address (needed for RMI). */
public final class NetUtil {

    private NetUtil() { }

    /**
     * Returns the local IP address that the OS would use to reach the given host.
     * A "connected" UDP socket sends no packets; it only asks the routing table.
     * This picks the correct Wi-Fi/Ethernet adapter even if the laptop has VPN or
     * virtual adapters.
     */
    public static String localIpToward(String remoteHost, int remotePort) {
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.connect(InetAddress.getByName(remoteHost), remotePort);
            InetAddress a = ds.getLocalAddress();
            if (a != null && !a.isAnyLocalAddress()) return a.getHostAddress();
        } catch (IOException | RuntimeException ignored) {
            // fall back to scanning the interfaces
        }
        return detectLocalIp();
    }

    /** Best guess of this laptop's LAN IPv4 address (skips loopback and virtual adapters). */
    public static String detectLocalIp() {
        String fallback = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                boolean looksVirtual = looksVirtual(ni);
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress()) continue;
                    if (a.isSiteLocalAddress() && !looksVirtual) return a.getHostAddress();
                    if (fallback == null) fallback = a.getHostAddress();
                }
            }
        } catch (SocketException ignored) {
            // use fallback below
        }
        if (fallback != null) return fallback;
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (UnknownHostException e) {
            return "127.0.0.1";
        }
    }

    /** All IPv4 addresses of this laptop, for display ("192.168.1.10 (Wi-Fi)"). */
    public static List<String> listLocalIps() {
        List<String> result = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) {
                        result.add(a.getHostAddress() + " (" + ni.getDisplayName() + ")");
                    }
                }
            }
        } catch (SocketException ignored) {
            // return what we have
        }
        return result;
    }

    private static boolean looksVirtual(NetworkInterface ni) {
        String n = (ni.getDisplayName() + " " + ni.getName()).toLowerCase();
        return n.contains("virtual") || n.contains("vmware") || n.contains("vbox")
                || n.contains("hyper-v") || n.contains("vethernet") || n.contains("docker") || n.contains("wsl");
    }
}
