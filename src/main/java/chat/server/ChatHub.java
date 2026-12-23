package chat.server;

import chat.security.CryptoBox;
import chat.security.GroupCode;
import chat.server.DataStore.Account;
import chat.server.DataStore.Group;
import chat.shared.Protocol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The server's brain: logins, who is online, and where each message goes.
 * Every method is synchronized, so only one thing happens at a time and everyone sees events in the same order.
 */
final class ChatHub {
    private static final int MAX_WRONG_PASSWORDS = 5;
    private static final long LOCK_MILLIS = 60_000;
    private static final int MAX_GROUPS_PER_PERSON = 50;
    private static final int MAX_GROUP_MEMBERS = 100;
    private static final int MAX_KEY_CHARS = 500;

    private final DataStore store;
    // One person can be logged in from several windows at once.
    private final Map<String, Set<ClientConnection>> online = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, Failures> failures = new HashMap<>();

    private record Failures(int count, long lockedUntil) {}

    ChatHub(DataStore store) {
        this.store = store;
    }

    // ---------- Logging in (these return an error, or null if it worked) ----------

    synchronized String register(ClientConnection client, String name, String loginKey, String publicKey,
                                 String privateKey) {
        if (!Protocol.isName(name)) {
            return "Names can use 1 to 16 letters, numbers or _";
        }
        if (!isLoginKey(loginKey) || !Protocol.isData(publicKey, MAX_KEY_CHARS)
                || !Protocol.isData(privateKey, MAX_KEY_CHARS)) {
            return "Bad request";
        }
        Account account;
        try {
            account = store.createAccount(name, loginKey, publicKey, privateKey);
        } catch (IOException e) {
            return "The server could not save your account";
        }
        if (account == null) {
            return "That name is already taken";
        }
        enter(client, account);
        return null;
    }

    synchronized String login(ClientConnection client, String name, String loginKey) {
        if (!Protocol.isName(name) || !isLoginKey(loginKey)) {
            return "Wrong name or password";
        }
        String key = name.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        Failures before = failures.get(key);
        if (before != null && before.lockedUntil() > now) {
            return "Too many wrong attempts. Wait a minute and try again";
        }
        Account account = store.checkLogin(name, loginKey);
        if (account == null) {
            int count = (before == null ? 0 : before.count()) + 1;
            if (failures.size() > 10_000) {
                failures.clear(); // don't let fake names fill the memory
            }
            failures.put(key, count >= MAX_WRONG_PASSWORDS ? new Failures(0, now + LOCK_MILLIS) : new Failures(count, 0));
            return "Wrong name or password";
        }
        failures.remove(key);
        enter(client, account);
        return null;
    }

    private void enter(ClientConnection client, Account account) {
        client.setName(account.name());
        client.send("WELCOME " + account.name() + " " + account.publicKey() + " " + account.privateKey());
        online.computeIfAbsent(account.name(), k -> new LinkedHashSet<>()).add(client);
        for (Group group : store.groupsOf(account.name())) {
            client.send(groupLine(group, account.name()));
            client.send(membersLine(group));
        }
        sendOnlineList();
    }

    synchronized void leave(ClientConnection client) {
        Set<ClientConnection> sessions = online.get(client.name());
        if (sessions != null) {
            sessions.remove(client);
            if (sessions.isEmpty()) {
                online.remove(client.name());
            }
        }
        sendOnlineList();
    }

    // ---------- Private chats ----------

    synchronized void findKey(ClientConnection client, String name) {
        if (!Protocol.isName(name)) {
            return;
        }
        Account account = store.account(name);
        client.send(account == null ? "NOKEY " + name : "KEY " + account.name() + " " + account.publicKey());
    }

    synchronized void privateMessage(ClientConnection client, String to, String encryptedText) {
        if (!Protocol.isName(to) || !Protocol.isData(encryptedText, Protocol.MAX_LINE_CHARS)) {
            return;
        }
        Account target = store.account(to);
        String me = client.name();
        if (target == null) {
            client.send("NOTE @" + to + " There is no account named " + to + ".");
        } else if (!online.containsKey(target.name())) {
            client.send("NOTE @" + target.name() + " " + target.name() + " is offline, so this message was not delivered.");
        } else if (!target.name().equalsIgnoreCase(me)) {
            // Each side gets the other person's public key, so it can make the chat key.
            String start = "DM " + me + " " + target.name() + " ";
            sendTo(target.name(), start + store.account(me).publicKey() + " " + encryptedText);
            sendTo(me, start + target.publicKey() + " " + encryptedText);
        }
    }

    // ---------- Groups ----------

    synchronized void createGroup(ClientConnection client, String encryptedName, String joinToken,
                                  String encryptedSecret) {
        if (!Protocol.isData(encryptedName, MAX_KEY_CHARS) || !isToken(joinToken)
                || !Protocol.isData(encryptedSecret, MAX_KEY_CHARS)) {
            return;
        }
        if (store.groupsOf(client.name()).size() >= MAX_GROUPS_PER_PERSON) {
            client.send("ERROR You can be in up to " + MAX_GROUPS_PER_PERSON + " groups.");
            return;
        }
        try {
            Group group = store.createGroup(client.name(), encryptedName, joinToken, encryptedSecret);
            sendTo(client.name(), groupLine(group, client.name()));
            sendTo(client.name(), membersLine(group));
        } catch (IOException e) {
            client.send("ERROR The server could not save the group.");
        }
    }

    synchronized void joinGroup(ClientConnection client, String id, String joinToken, String encryptedSecret) {
        Group group = GroupCode.isValidId(id) ? store.group(id) : null;
        if (group == null || !isToken(joinToken) || !Protocol.isData(encryptedSecret, MAX_KEY_CHARS)
                || !sameText(group.joinToken, joinToken)) {
            client.send("ERROR No group with that code.");
            return;
        }
        String me = client.name();
        if (group.members.containsKey(me)) {
            client.send(groupLine(group, me)); // already in it
            return;
        }
        if (group.members.size() >= MAX_GROUP_MEMBERS) {
            client.send("ERROR That group is full.");
            return;
        }
        if (store.groupsOf(me).size() >= MAX_GROUPS_PER_PERSON) {
            client.send("ERROR You can be in up to " + MAX_GROUPS_PER_PERSON + " groups.");
            return;
        }
        try {
            store.addMember(group, me, encryptedSecret);
        } catch (IOException e) {
            client.send("ERROR The server could not save that.");
            return;
        }
        sendTo(me, groupLine(group, me));
        sendToGroup(group, membersLine(group));
        sendToGroup(group, "NOTE #" + group.id + " " + me + " joined the group.");
    }

    synchronized void leaveGroup(ClientConnection client, String id) {
        Group group = GroupCode.isValidId(id) ? store.group(id) : null;
        String me = client.name();
        if (group == null || !group.members.containsKey(me)) {
            return;
        }
        try {
            store.removeMember(group, me);
        } catch (IOException e) {
            client.send("ERROR The server could not save that.");
            return;
        }
        sendTo(me, "LEFT " + group.id);
        sendToGroup(group, membersLine(group));
        sendToGroup(group, "NOTE #" + group.id + " " + me + " left the group.");
    }

    synchronized void groupMessage(ClientConnection client, String id, String encryptedText) {
        if (!GroupCode.isValidId(id) || !Protocol.isData(encryptedText, Protocol.MAX_LINE_CHARS)) {
            return;
        }
        Group group = store.group(id);
        if (group == null || !group.members.containsKey(client.name())) {
            client.send("NOTE #" + id + " You are not in this group.");
            return;
        }
        sendToGroup(group, "GMSG " + group.id + " " + client.name() + " " + encryptedText);
    }

    // ---------- Typing ----------

    /** Passes "someone is typing" on to the other people in the conversation, never back to the typer. */
    synchronized void typing(ClientConnection client, String conversation) {
        String me = client.name();
        String target = conversation.substring(1);
        if (conversation.startsWith("@")) {
            if (Protocol.isName(target) && !target.equalsIgnoreCase(me)) {
                sendTo(target, "TYPING @" + me + " " + me); // they see it in their chat with me
            }
        } else if (conversation.startsWith("#")) {
            Group group = GroupCode.isValidId(target) ? store.group(target) : null;
            if (group != null && group.members.containsKey(me)) {
                String line = "TYPING #" + group.id + " " + me;
                group.members.keySet().stream()
                        .filter(member -> !member.equalsIgnoreCase(me))
                        .forEach(member -> sendTo(member, line));
            }
        }
    }

    synchronized void disconnectAll() {
        online.values().forEach(sessions -> sessions.forEach(ClientConnection::disconnect));
    }

    // ---------- Helpers ----------

    private void sendTo(String name, String line) {
        online.getOrDefault(name, Set.of()).forEach(client -> client.send(line));
    }

    private void sendToGroup(Group group, String line) {
        group.members.keySet().forEach(member -> sendTo(member, line));
    }

    private void sendOnlineList() {
        String line = "ONLINE " + String.join(",", online.keySet());
        online.keySet().forEach(name -> sendTo(name, line));
    }

    private static String groupLine(Group group, String member) {
        return "GROUP " + group.id + " " + group.encryptedName + " " + group.members.get(member);
    }

    private static String membersLine(Group group) {
        return "MEMBERS " + group.id + " " + String.join(",", group.members.keySet());
    }

    private static boolean isLoginKey(String text) {
        return isToken(text);
    }

    /** A base64 value that holds exactly 32 bytes. */
    private static boolean isToken(String text) {
        if (!Protocol.isData(text, 64)) {
            return false;
        }
        try {
            return Base64.getDecoder().decode(text).length == CryptoBox.KEY_BYTES;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean sameText(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
