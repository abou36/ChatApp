package chat.ui;

import chat.client.ChatClient;
import chat.client.ChatListener;
import chat.shared.Protocol;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.net.ConnectException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** The window. Connects the screens to the network. Start ChatServer first. */
public final class ChatApp extends JFrame implements ChatListener, ChatScreen.Actions {
    private final CardLayout cards = new CardLayout();
    private final JPanel root = new JPanel(cards);
    final LoginScreen loginScreen = new LoginScreen(this::logIn);
    final ChatScreen chatScreen = new ChatScreen(this);

    ChatClient client;
    private String waitingForKey;   // the person we asked to chat with
    private boolean openNextGroup;  // open the next group that arrives (one we just made or joined)

    ChatApp() {
        super("Encrypted Chat");
        root.add(loginScreen, "login");
        root.add(chatScreen, "chat");
        setContentPane(root);
        setSize(920, 600);
        setMinimumSize(new Dimension(720, 520));
        setLocationRelativeTo(null);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                disconnect();
            }
        });
    }

    // ---------- Logging in ----------

    private void logIn(boolean createAccount, String host, String name, char[] password) {
        // Making the keys takes about a second, so do it in the background to keep the window responsive.
        Thread.ofVirtual().start(() -> {
            try {
                ChatClient connected = createAccount
                        ? ChatClient.register(host, Protocol.DEFAULT_PORT, name, password)
                        : ChatClient.login(host, Protocol.DEFAULT_PORT, name, password);
                SwingUtilities.invokeLater(() -> openChat(connected));
            } catch (IOException | GeneralSecurityException e) {
                String reason = e instanceof ConnectException
                        ? "No server found. Is ChatServer running?"
                        : Objects.requireNonNullElse(e.getMessage(), "Could not connect");
                SwingUtilities.invokeLater(() -> loginScreen.showError(reason));
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    private void openChat(ChatClient connected) {
        client = connected;
        loginScreen.clearPasswords();
        chatScreen.setMe(client.name());
        setTitle("Encrypted Chat: " + client.name());
        cards.show(root, "chat");
        client.start(this);
    }

    private void disconnect() {
        if (client != null) {
            try {
                client.close();
            } catch (IOException ignored) {
                // we are leaving anyway
            }
        }
    }

    // ---------- Actions from the chat screen ----------

    @Override
    public boolean send(String conversation, String text) {
        try {
            if (conversation.startsWith("@")) {
                client.sendPrivate(conversation.substring(1), text);
            } else {
                client.sendGroup(conversation.substring(1), text);
            }
            return true;
        } catch (IOException | GeneralSecurityException e) {
            chatScreen.showWarning(conversation, "Not sent: " + e.getMessage());
            return false;
        }
    }

    @Override
    public void startPrivate(String name) {
        if (!Protocol.isName(name)) {
            chatScreen.showError("Names use 1 to 16 letters, numbers or _.");
        } else if (name.equalsIgnoreCase(client.name())) {
            chatScreen.showError("That's you. Pick someone else.");
        } else {
            waitingForKey = name;
            run(() -> client.requestKey(name));
        }
    }

    @Override
    public void createGroup(String name) {
        openNextGroup = true;
        run(() -> client.createGroup(name));
    }

    @Override
    public void joinGroup(String code) {
        try {
            openNextGroup = true;
            client.joinGroup(code);
        } catch (IllegalArgumentException e) {
            openNextGroup = false;
            chatScreen.showError("That code doesn't look right. It looks like ABC234-DEFG-HJKL-MNPQ-RSTU.");
        } catch (IOException | GeneralSecurityException e) {
            chatScreen.showError("Could not reach the server: " + e.getMessage());
        }
    }

    @Override
    public void leaveGroup(String groupId) {
        run(() -> client.leaveGroup(groupId));
    }

    @Override
    public void typing(String conversation) {
        try {
            client.sendTyping(conversation);
        } catch (IOException e) {
            // Not worth bothering anyone about. If the connection is gone, onDisconnected says so.
        }
    }

    @Override
    public String safetyCode(String name) {
        return client == null ? null : client.safetyCode(name);
    }

    private interface NetworkTask {
        void run() throws IOException, GeneralSecurityException;
    }

    private void run(NetworkTask task) {
        try {
            task.run();
        } catch (IOException | GeneralSecurityException e) {
            chatScreen.showError("Could not do that: " + e.getMessage());
        }
    }

    // ---------- Events from the network (moved onto the window's thread) ----------

    @Override
    public void onGroup(String groupId, String groupName, String inviteCode) {
        SwingUtilities.invokeLater(() -> {
            chatScreen.addGroup(groupId, groupName, inviteCode, openNextGroup);
            openNextGroup = false;
        });
    }

    @Override
    public void onGroupLeft(String groupId) {
        SwingUtilities.invokeLater(() -> chatScreen.removeGroup(groupId));
    }

    @Override
    public void onMembers(String groupId, List<String> names) {
        SwingUtilities.invokeLater(() -> chatScreen.setMembers(groupId, names));
    }

    @Override
    public void onOnline(List<String> names) {
        SwingUtilities.invokeLater(() -> chatScreen.setOnline(names));
    }

    @Override
    public void onKey(String name, boolean found) {
        SwingUtilities.invokeLater(() -> {
            if (waitingForKey == null || !waitingForKey.equalsIgnoreCase(name)) {
                return;
            }
            waitingForKey = null;
            if (found) {
                chatScreen.openPrivate(name);
            } else {
                chatScreen.showError("There is no account named " + name + ".");
            }
        });
    }

    @Override
    public void onMessage(String conversation, String sender, String text) {
        SwingUtilities.invokeLater(() -> chatScreen.showMessage(conversation, sender, text));
    }

    @Override
    public void onUnreadable(String conversation, String sender) {
        SwingUtilities.invokeLater(() ->
                chatScreen.showWarning(conversation, "Couldn't decrypt a message from " + sender + "."));
    }

    @Override
    public void onTyping(String conversation, String name) {
        SwingUtilities.invokeLater(() -> chatScreen.showTyping(conversation, name));
    }

    @Override
    public void onNote(String conversation, String text) {
        SwingUtilities.invokeLater(() -> chatScreen.showNote(conversation, text));
    }

    @Override
    public void onError(String text) {
        SwingUtilities.invokeLater(() -> {
            openNextGroup = false;
            chatScreen.showError(text);
        });
    }

    @Override
    public void onDisconnected() {
        SwingUtilities.invokeLater(chatScreen::showDisconnected);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new ChatApp().setVisible(true));
    }
}
