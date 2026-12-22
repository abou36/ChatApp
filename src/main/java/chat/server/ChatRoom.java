package chat.server;

import java.util.Map;
import java.util.TreeMap;

/**
 * Knows who is online and sends messages to all of them.
 * The methods are synchronized so everyone sees joins, leaves and messages in the same order.
 */
final class ChatRoom {
    private final Map<String, ClientConnection> clients = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** Returns false if the name is already taken. */
    synchronized boolean join(String name, ClientConnection client) {
        if (clients.containsKey(name)) {
            return false;
        }
        client.send("OK");
        clients.put(name, client);
        System.out.println(name + " joined");
        broadcast("INFO " + name + " joined");
        sendUserList();
        return true;
    }

    synchronized void leave(String name) {
        clients.remove(name);
        System.out.println(name + " left");
        broadcast("INFO " + name + " left");
        sendUserList();
    }

    synchronized void broadcast(String line) {
        clients.values().forEach(client -> client.send(line));
    }

    synchronized void disconnectAll() {
        clients.values().forEach(ClientConnection::disconnect);
    }

    private void sendUserList() {
        broadcast("USERS " + String.join(",", clients.keySet()));
    }
}
