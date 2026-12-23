package chat.client;

import chat.security.CryptoBox;
import chat.security.GroupCode;
import chat.security.Identity;
import chat.security.Passwords;
import chat.shared.Protocol;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The network side of the app. All encryption and decryption happens here, on your computer.
 * It knows nothing about the window.
 */
public final class ChatClient implements AutoCloseable {
    // Labels for what each encrypted value is, so one can't be swapped for another.
    private static final String PRIVATE_KEY = "vault|private-key";
    private static final String GROUP_SECRET = "vault|group-secret";
    private static final String GROUP_NAME = "group-name";

    private final Socket socket = new Socket();
    private final BufferedReader in;
    private final OutputStream out;
    private final CryptoBox vault;
    private final String name;
    private final Identity identity;
    private final Map<String, GroupCode> groups = new ConcurrentHashMap<>();
    private final Map<String, String> publicKeys = new ConcurrentHashMap<>(); // lowercase name -> key

    /** Creates an account and logs in. Takes about a second, so don't call it from the window's thread. */
    public static ChatClient register(String host, int port, String name, char[] password)
            throws IOException, GeneralSecurityException {
        Passwords.AccountKeys keys = Passwords.derive(name, password);
        CryptoBox vault = new CryptoBox(keys.vaultKey());
        Identity identity = Identity.generate();
        String request = "REGISTER " + name + " " + keys.loginKey() + " " + identity.publicKey() + " "
                + vault.encryptBytes(PRIVATE_KEY, identity.privateKeyBytes());
        return new ChatClient(host, port, request, vault);
    }

    /** Logs in. Takes about a second, so don't call it from the window's thread. */
    public static ChatClient login(String host, int port, String name, char[] password)
            throws IOException, GeneralSecurityException {
        Passwords.AccountKeys keys = Passwords.derive(name, password);
        return new ChatClient(host, port, "LOGIN " + name + " " + keys.loginKey(), new CryptoBox(keys.vaultKey()));
    }

    private ChatClient(String host, int port, String request, CryptoBox vault)
            throws IOException, GeneralSecurityException {
        this.vault = vault;
        try {
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout(10_000);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = socket.getOutputStream();
            writeLine(request);

            String line = Protocol.readLine(in);
            if (line == null) {
                throw new IOException("The server closed the connection");
            }
            if (line.startsWith("ERROR ")) {
                throw new IOException(line.substring(6));
            }
            String[] p = line.split(" ");
            if (p.length != 4 || !p[0].equals("WELCOME")) {
                throw new IOException("Unexpected reply from server");
            }
            name = p[1];
            identity = Identity.restore(p[2], vault.decryptBytes(PRIVATE_KEY, p[3]));
            socket.setSoTimeout(0);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            socket.close();
            throw e;
        }
    }

    /** Your name, spelled the way it was when you created the account. */
    public String name() {
        return name;
    }

    /** Starts listening for messages in the background. */
    public void start(ChatListener listener) {
        Thread.ofVirtual().start(() -> {
            try {
                String line;
                while ((line = Protocol.readLine(in)) != null) {
                    receive(line, listener);
                }
            } catch (IOException e) {
                // connection lost, reported below
            }
            listener.onDisconnected();
        });
    }

    // ---------- Things you can do ----------

    /** Asks for someone's public key. The answer comes back as onKey. */
    public void requestKey(String other) throws IOException {
        if (!Protocol.isName(other)) {
            throw new IOException("Names use 1 to 16 letters, numbers or _");
        }
        writeLine("KEY " + other);
    }

    public void sendPrivate(String to, String text) throws IOException, GeneralSecurityException {
        checkLength(text);
        String theirKey = publicKeys.get(lower(to));
        if (theirKey == null) {
            throw new IOException("Start the chat with " + to + " first");
        }
        CryptoBox box = new CryptoBox(identity.privateChatKey(name, to, theirKey));
        writeLine("DM " + to + " " + box.encrypt(privateContext(name, to), text));
    }

    /** Makes a new group. Its invite code is made here and never sent to the server. */
    public void createGroup(String groupName) throws IOException, GeneralSecurityException {
        String trimmed = groupName.trim();
        if (trimmed.isEmpty() || trimmed.length() > Protocol.MAX_GROUP_NAME_CHARS) {
            throw new IOException("Group names can be 1 to " + Protocol.MAX_GROUP_NAME_CHARS + " characters");
        }
        String secret = GroupCode.newSecret();
        String encryptedName = new CryptoBox(GroupCode.keyFor(secret)).encrypt(GROUP_NAME, trimmed);
        writeLine("CREATE_GROUP " + encryptedName + " " + GroupCode.joinTokenFor(secret) + " "
                + vault.encrypt(GROUP_SECRET, secret));
    }

    /** Throws IllegalArgumentException if the code isn't in the right format. */
    public void joinGroup(String inviteCode) throws IOException, GeneralSecurityException {
        GroupCode code = GroupCode.parse(inviteCode);
        writeLine("JOIN_GROUP " + code.id() + " " + code.joinToken() + " " + vault.encrypt(GROUP_SECRET, code.secret()));
    }

    public void leaveGroup(String groupId) throws IOException {
        writeLine("LEAVE_GROUP " + groupId);
    }

    public void sendGroup(String groupId, String text) throws IOException, GeneralSecurityException {
        checkLength(text);
        GroupCode code = groups.get(groupId);
        if (code == null) {
            throw new IOException("You are not in this group");
        }
        writeLine("GMSG " + groupId + " " + new CryptoBox(code.key()).encrypt(groupContext(groupId, name), text));
    }

    /**
     * Tells the others in a conversation that you are typing ("@name" or "#groupId").
     * Only says that you type, never what. The window decides how often to call this.
     */
    public void sendTyping(String conversation) throws IOException {
        String target = conversation.substring(1);
        boolean valid = conversation.startsWith("@") ? Protocol.isName(target)
                : conversation.startsWith("#") && GroupCode.isValidId(target);
        if (!valid) {
            throw new IOException("Unknown conversation");
        }
        writeLine("TYPING " + conversation);
    }

    /** The code to compare with someone in person, or null if we don't have their key yet. */
    public String safetyCode(String other) {
        String theirKey = publicKeys.get(lower(other));
        return theirKey == null ? null : Identity.safetyCode(identity.publicKey(), theirKey);
    }

    // ---------- Receiving ----------

    private void receive(String line, ChatListener listener) {
        String[] p = line.split(" ");
        try {
            switch (p[0]) {
                case "GROUP" -> receiveGroup(p, listener);
                case "LEFT" -> {
                    groups.remove(p[1]);
                    listener.onGroupLeft(p[1]);
                }
                case "MEMBERS" -> listener.onMembers(p[1], names(p, 2));
                case "ONLINE" -> listener.onOnline(names(p, 1));
                case "KEY" -> {
                    rememberKey(p[1], p[2], listener);
                    listener.onKey(p[1], true);
                }
                case "NOKEY" -> listener.onKey(p[1], false);
                case "DM" -> receivePrivate(p, listener);
                case "GMSG" -> receiveGroupMessage(p, listener);
                case "TYPING" -> listener.onTyping(p[1], p[2]);
                case "NOTE" -> {
                    String[] note = line.split(" ", 3);
                    listener.onNote(note[1], note.length > 2 ? note[2] : "");
                }
                case "ERROR" -> listener.onError(line.length() > 6 ? line.substring(6) : "Something went wrong");
                default -> { } // ignore anything we don't know
            }
        } catch (GeneralSecurityException | RuntimeException e) {
            // A broken line from the server. Skip it instead of crashing.
        }
    }

    private void receiveGroup(String[] p, ChatListener listener) throws GeneralSecurityException {
        GroupCode code = new GroupCode(p[1], vault.decrypt(GROUP_SECRET, p[3]));
        String groupName = new CryptoBox(code.key()).decrypt(GROUP_NAME, p[2]);
        groups.put(code.id(), code);
        listener.onGroup(code.id(), groupName, code.toString());
    }

    private void receivePrivate(String[] p, ChatListener listener) {
        String from = p[1];
        String to = p[2];
        String partner = from.equalsIgnoreCase(name) ? to : from;
        rememberKey(partner, p[3], listener);
        try {
            CryptoBox box = new CryptoBox(identity.privateChatKey(name, partner, p[3]));
            listener.onMessage("@" + partner, from, box.decrypt(privateContext(from, to), p[4]));
        } catch (GeneralSecurityException e) {
            listener.onUnreadable("@" + partner, from);
        }
    }

    private void receiveGroupMessage(String[] p, ChatListener listener) {
        GroupCode code = groups.get(p[1]);
        if (code == null) {
            return;
        }
        String conversation = "#" + p[1];
        try {
            String text = new CryptoBox(code.key()).decrypt(groupContext(p[1], p[2]), p[3]);
            listener.onMessage(conversation, p[2], text);
        } catch (GeneralSecurityException e) {
            listener.onUnreadable(conversation, p[2]);
        }
    }

    /** Warns if someone's key changes, because that could mean the server is faking it. */
    private void rememberKey(String person, String key, ChatListener listener) {
        String old = publicKeys.put(lower(person), key);
        if (old != null && !old.equals(key)) {
            listener.onNote("@" + person, "Warning: " + person + "'s safety code changed. "
                    + "Check it with them before trusting new messages.");
        }
    }

    // ---------- Helpers ----------

    private static String privateContext(String from, String to) {
        return "private|" + lower(from) + "|" + lower(to);
    }

    private static String groupContext(String groupId, String from) {
        return "group|" + groupId + "|" + lower(from);
    }

    private static List<String> names(String[] p, int index) {
        return p.length > index && !p[index].isEmpty() ? List.of(p[index].split(",")) : List.of();
    }

    private static String lower(String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    private static void checkLength(String text) throws IOException {
        if (text.length() > Protocol.MAX_MESSAGE_CHARS) {
            throw new IOException("Messages can be up to " + Protocol.MAX_MESSAGE_CHARS + " characters");
        }
    }

    private synchronized void writeLine(String line) throws IOException {
        Protocol.writeLine(out, line);
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
