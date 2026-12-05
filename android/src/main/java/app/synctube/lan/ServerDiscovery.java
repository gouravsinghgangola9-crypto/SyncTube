package app.synctube.lan;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

final class ServerDiscovery {
    static final int PORT = 3000;
    private static final int RESPONSE_WINDOW_MS = 1200;
    private static final String NAME_REQUEST_PADDING = "00000000000000000000000000000000"
            + "00000000000000000000000000000000";

    record Laptop(String address, String name) {
        String title() {
            return name.isEmpty() ? "SyncTube laptop" : name;
        }
    }

    private ServerDiscovery() {}

    static List<Laptop> findServers(int port) throws IOException {
        String nonce = UUID.randomUUID().toString().replace("-", "");
        byte[] query = ("SYNCTUBE_DISCOVER_V1 " + nonce).getBytes(StandardCharsets.US_ASCII);
        // Padding bounds the name-bearing response to the size of the request.
        byte[] namedQuery = ("SYNCTUBE_DISCOVER_V2 " + nonce + " " + NAME_REQUEST_PADDING)
                .getBytes(StandardCharsets.US_ASCII);
        String expectedReply = "SYNCTUBE_SERVER_V1 " + nonce;
        String namedReply = "SYNCTUBE_SERVER_V2 " + nonce + " ";
        Map<String, Laptop> hosts = new LinkedHashMap<>();

        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            boolean sent = false;
            for (InetAddress target : broadcastAddresses()) {
                try {
                    socket.send(new DatagramPacket(query, query.length, target, port));
                    sent = true;
                    socket.send(new DatagramPacket(namedQuery, namedQuery.length, target, port));
                } catch (IOException ignored) {
                    // The device can have inactive interfaces or no broadcast route.
                }
            }
            if (!sent) return new ArrayList<>();

            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RESPONSE_WINDOW_MS);
            byte[] buffer = new byte[128];
            DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
            while (!Thread.currentThread().isInterrupted()) {
                long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remaining <= 0) break;
                socket.setSoTimeout((int) remaining);
                reply.setLength(buffer.length);
                try {
                    socket.receive(reply);
                } catch (SocketTimeoutException timeout) {
                    break;
                }
                InetAddress source = reply.getAddress();
                if (reply.getPort() != port || !(source instanceof Inet4Address) || source.isLoopbackAddress()) continue;
                String address = source.getHostAddress();
                String response = new String(buffer, 0, reply.getLength(), StandardCharsets.US_ASCII);
                if (response.equals(expectedReply)) hosts.putIfAbsent(address, new Laptop(address, ""));
                if (!response.startsWith(namedReply)) continue;
                String name = response.substring(namedReply.length());
                if (name.matches("[a-zA-Z0-9._ -]{1,64}") && !name.trim().isEmpty()) {
                    hosts.put(address, new Laptop(address, name.trim()));
                }
            }
        }
        return new ArrayList<>(hosts.values());
    }

    private static Set<InetAddress> broadcastAddresses() throws IOException {
        Set<InetAddress> targets = new LinkedHashSet<>();
        targets.add(InetAddress.getByName("255.255.255.255"));
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        while (interfaces != null && interfaces.hasMoreElements()) {
            NetworkInterface network = interfaces.nextElement();
            if (!network.isUp() || network.isLoopback()) continue;
            for (InterfaceAddress address : network.getInterfaceAddresses()) {
                if (address.getBroadcast() instanceof Inet4Address) targets.add(address.getBroadcast());
            }
        }
        return targets;
    }
}
