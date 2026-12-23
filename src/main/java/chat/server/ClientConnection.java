package chat.server;

import chat.shared.Protocol;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/** The server's side of one connected window: reads its requests and passes them to the hub. */
final class ClientConnection {
    private static final int LOGIN_TIMEOUT_MS = 10_000;
    private static final int MAX_WAITING_LINES = 500;
    private static final long TYPING_GAP_MS = 1000;

    private final Socket socket;
    private final ChatHub hub;
    // Lines waiting to be sent. A slow connection only fills its own queue, it can't freeze the others.
    private final BlockingQueue<String> outbox = new ArrayBlockingQueue<>(MAX_WAITING_LINES);
    private volatile String name;
    private long lastTyping; // when this window last sent TYPING

    ClientConnection(Socket socket, ChatHub hub) {
        this.socket = socket;
        this.hub = hub;
    }

    /** Handles this window from login until it disconnects. */
    void run() {
        Thread writer = null;
        boolean loggedIn = false;
        try (socket) {
            var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = socket.getOutputStream();

            socket.setSoTimeout(LOGIN_TIMEOUT_MS);
            String error = logIn(Protocol.readLine(in));
            if (error != null) {
                Protocol.writeLine(out, "ERROR " + error);
                return;
            }
            loggedIn = true;
            socket.setSoTimeout(0);
            writer = Thread.ofVirtual().start(() -> sendWaitingLines(out));

            String line;
            while ((line = Protocol.readLine(in)) != null) {
                handle(line.split(" "));
            }
        } catch (IOException e) {
            // They disconnected or broke the rules. Cleanup happens below.
        } finally {
            if (loggedIn) {
                hub.leave(this);
            }
            if (writer != null) {
                writer.interrupt();
            }
        }
    }

    /** Returns an error, or null once logged in. */
    private String logIn(String line) {
        if (line == null) {
            return "No request";
        }
        String[] p = line.split(" ");
        if (p[0].equals("REGISTER") && p.length == 5) {
            return hub.register(this, p[1], p[2], p[3], p[4]);
        }
        if (p[0].equals("LOGIN") && p.length == 3) {
            return hub.login(this, p[1], p[2]);
        }
        return "Unexpected request";
    }

    private void handle(String[] p) {
        switch (p[0]) {
            case "KEY" -> { if (p.length == 2) hub.findKey(this, p[1]); }
            case "DM" -> { if (p.length == 3) hub.privateMessage(this, p[1], p[2]); }
            case "GMSG" -> { if (p.length == 3) hub.groupMessage(this, p[1], p[2]); }
            case "CREATE_GROUP" -> { if (p.length == 4) hub.createGroup(this, p[1], p[2], p[3]); }
            case "JOIN_GROUP" -> { if (p.length == 4) hub.joinGroup(this, p[1], p[2], p[3]); }
            case "LEAVE_GROUP" -> { if (p.length == 2) hub.leaveGroup(this, p[1]); }
            case "TYPING" -> { if (p.length == 2 && typingAllowed()) hub.typing(this, p[1]); }
            default -> { } // ignore anything we don't know
        }
    }

    /**
     * Allows one TYPING per second. A normal app sends one every few seconds, so anything
     * faster is a broken or hostile client trying to flood everyone. Extra ones are dropped.
     */
    private boolean typingAllowed() {
        long now = System.currentTimeMillis();
        if (now - lastTyping < TYPING_GAP_MS) {
            return false;
        }
        lastTyping = now;
        return true;
    }

    String name() {
        return name;
    }

    void setName(String name) {
        this.name = name;
    }

    /** Queues a line for this window. */
    void send(String line) {
        if (!outbox.offer(line)) {
            disconnect(); // too far behind
        }
    }

    void disconnect() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // nothing left to do
        }
    }

    private void sendWaitingLines(OutputStream out) {
        try {
            while (true) {
                Protocol.writeLine(out, outbox.take());
            }
        } catch (IOException | InterruptedException e) {
            disconnect();
        }
    }
}
