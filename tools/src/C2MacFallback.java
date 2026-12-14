import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;

/**
 * Cultris II identifies the client by the MAC address of the network interface
 * used for the server connection. VPN tunnels (utun, WireGuard, etc.) have no
 * MAC, which makes the server drop the connection ("Lost connection to
 * GEWALTIG.net").
 *
 * When that happens we do NOT leak the machine's real hardware address through
 * the tunnel. Instead we use a random, locally administered MAC that is
 * generated once and persisted, so the server sees a stable ID across sessions:
 *   ~/Library/Application Support/Cultris II/hardware-id.txt
 * Delete that file to get a new ID.
 */
public final class C2MacFallback {
    private static byte[] cached;

    private C2MacFallback() {}

    public static byte[] hardwareAddress(NetworkInterface ni) throws java.net.SocketException {
        byte[] mac = ni == null ? null : ni.getHardwareAddress();
        if (isUsable(mac)) {
            return mac;
        }
        try {
            return dummyAddress();
        } catch (Exception e) {
            return mac;
        }
    }

    private static synchronized byte[] dummyAddress() throws Exception {
        if (cached != null) {
            return cached.clone();
        }
        Path file = Paths.get(System.getProperty("user.home"),
                "Library", "Application Support", "Cultris II", "hardware-id.txt");
        if (Files.isRegularFile(file)) {
            byte[] parsed = parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim());
            if (isUsable(parsed)) {
                cached = parsed;
                return cached.clone();
            }
        }
        byte[] mac = new byte[6];
        new SecureRandom().nextBytes(mac);
        mac[0] = (byte) ((mac[0] & 0xFC) | 0x02); // locally administered, unicast
        Files.createDirectories(file.getParent());
        Files.write(file, (format(mac) + "\n").getBytes(StandardCharsets.UTF_8));
        cached = mac;
        return cached.clone();
    }

    private static byte[] parse(String s) {
        String[] parts = s.split("[-:]");
        if (parts.length != 6) {
            return null;
        }
        byte[] mac = new byte[6];
        try {
            for (int i = 0; i < 6; i++) {
                mac[i] = (byte) Integer.parseInt(parts[i], 16);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return mac;
    }

    private static String format(byte[] mac) {
        return String.format("%02X-%02X-%02X-%02X-%02X-%02X",
                mac[0], mac[1], mac[2], mac[3], mac[4], mac[5]);
    }

    private static boolean isUsable(byte[] mac) {
        if (mac == null || mac.length != 6) {
            return false;
        }
        for (byte b : mac) {
            if (b != 0) {
                return true;
            }
        }
        return false;
    }
}
