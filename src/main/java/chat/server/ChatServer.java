package chat.server;

import chat.shared.Protocol;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;

/**
 * Accepts connections. Run this first.
 *
 * Accounts and groups are saved in a folder called EncryptedChatData in your home folder,
 * so they stay when the server restarts. Run with "lan" to let other computers join.
 */
public final class ChatServer implements AutoCloseable {
    private static final int MAX_CONNECTIONS = 50;

    private final ServerSocket serverSocket;
    private final ChatHub hub;
    private final Semaphore slots = new Semaphore(MAX_CONNECTIONS);

    public ChatServer(int port, boolean allowOtherComputers, Path dataFolder) throws IOException {
        hub = new ChatHub(new DataStore(dataFolder));
        InetAddress address = allowOtherComputers ? null : InetAddress.getLoopbackAddress();
        serverSocket = new ServerSocket(port, 50, address);
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    /** Accepts clients until the server is closed. Each one gets its own virtual thread. */
    public void run() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                if (slots.tryAcquire()) {
                    Thread.ofVirtual().start(() -> {
                        try {
                            new ClientConnection(socket, hub).run();
                        } finally {
                            slots.release();
                        }
                    });
                } else {
                    socket.close(); // full
                }
            } catch (IOException e) {
                if (!serverSocket.isClosed()) {
                    System.err.println("Could not accept a client: " + e.getMessage());
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        hub.disconnectAll();
    }

    public static void main(String[] args) throws IOException {
        boolean lan = args.length > 0 && args[0].equalsIgnoreCase("lan");
        Path data = Path.of(System.getProperty("user.home"), "EncryptedChatData");
        try (ChatServer server = new ChatServer(Protocol.DEFAULT_PORT, lan, data)) {
            System.out.println("Chat server running on port " + server.port()
                    + (lan ? " (other computers can join)" : " (this computer only)"));
            System.out.println("Saving accounts in " + data.toAbsolutePath());
            server.run();
        }
    }
}
