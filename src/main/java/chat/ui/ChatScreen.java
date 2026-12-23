package chat.ui;

import chat.shared.Protocol;

import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.ListSelectionModel;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** The main screen: your chats on the left, the open conversation on the right. */
final class ChatScreen extends JPanel {

    /** What this screen asks the app to do. */
    interface Actions {
        boolean send(String conversation, String text);
        void startPrivate(String name);
        void createGroup(String name);
        void joinGroup(String code);
        void leaveGroup(String groupId);
        void typing(String conversation);
        String safetyCode(String name);

    }

    /** One chat in the list: a group ("#id") or a private chat ("@name"). */
    private static final class Conversation {
        final String id;
        final String title;
        final String inviteCode; // groups only
        final StyledDocument messages = new DefaultStyledDocument();
        List<String> members = List.of();
        int unread;

        Conversation(String id, String title, String inviteCode) {
            this.id = id;
            this.title = title;
            this.inviteCode = inviteCode;
        }

        boolean isGroup() {
            return id.startsWith("#");
        }

        /** The group id, or the other person's name. */
        String target() {
            return id.substring(1);
        }
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final long SEND_TYPING_EVERY_MS = 3000; // how often we tell others we're still typing
    private static final long SHOW_TYPING_FOR_MS = 4000;  // how long "is typing" stays without a new signal

    private final Actions actions;
    private final Map<String, Conversation> conversations = new HashMap<>(); // key: id in lowercase
    private final DefaultListModel<Conversation> chatList = new DefaultListModel<>();
    private final JList<Conversation> chatListView = new JList<>(chatList);
    private final Set<String> online = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final JTextPane messageView = new JTextPane();
    private final StyledDocument noMessages = new DefaultStyledDocument();
    private final JLabel meLabel = Theme.plain(" ", Theme.MUTED);
    private final JLabel titleLabel = Theme.plain(" ", Theme.TEXT);
    private final JLabel subtitleLabel = Theme.plain(" ", Theme.MUTED);
    private final JLabel codeLabel = Theme.plain(" ", Theme.MUTED);
    private final JLabel typingLabel = Theme.plain(" ", Theme.MUTED);
    // conversation (lowercase) -> who is typing there -> when we last heard from them
    private final Map<String, Map<String, Long>> typing = new HashMap<>();
    private String lastTypingConversation;
    private long lastTypingSent;
    final JButton privateButton = Theme.secondaryButton("+ Private chat");
    final JButton groupButton = Theme.secondaryButton("+ New group");
    final JButton joinButton = Theme.secondaryButton("Join with code");
    private final JButton copyButton = Theme.secondaryButton("Copy code");
    private final JButton leaveButton = Theme.secondaryButton("Leave");
    final JTextField messageField = Theme.field(new JTextField());
    final JButton sendButton = Theme.button("Send");
    private String myName = "";
    private Conversation current;
    private boolean connected = true;

    ChatScreen(Actions actions) {
        super(new BorderLayout());
        this.actions = actions;
        JPanel main = new JPanel(new BorderLayout());
        main.add(header(), BorderLayout.NORTH);
        main.add(messageArea(), BorderLayout.CENTER);
        main.add(messageBar(), BorderLayout.SOUTH);
        add(sidebar(), BorderLayout.WEST);
        add(main, BorderLayout.CENTER);
        open(null);
        // Every second, hide "is typing" for anyone who went quiet.
        new javax.swing.Timer(1000, e -> updateTyping()).start();
    }

    // ---------- Layout ----------

    private JPanel sidebar() {
        meLabel.setFont(Theme.SMALL);
        JPanel buttons = new JPanel(new GridLayout(0, 1, 0, 6));
        buttons.setOpaque(false);
        buttons.setBorder(new EmptyBorder(12, 12, 12, 12));
        buttons.add(meLabel);
        buttons.add(privateButton);
        buttons.add(groupButton);
        buttons.add(joinButton);
        privateButton.addActionListener(e -> askPrivate());
        groupButton.addActionListener(e -> askGroup());
        joinButton.addActionListener(e -> askJoin());

        chatListView.setBackground(Theme.PANEL);
        chatListView.setCellRenderer(new ChatCell());
        chatListView.setFixedCellHeight(38);
        chatListView.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        chatListView.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                open(chatListView.getSelectedValue());
            }
        });
        JScrollPane scroll = new JScrollPane(chatListView);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(Theme.PANEL);

        JPanel side = new JPanel(new BorderLayout());
        side.setBackground(Theme.PANEL);
        side.setPreferredSize(new Dimension(230, 0));
        side.add(buttons, BorderLayout.NORTH);
        side.add(scroll, BorderLayout.CENTER);
        return side;
    }

    private JPanel header() {
        titleLabel.setFont(Theme.TITLE);
        subtitleLabel.setFont(Theme.SMALL);
        codeLabel.setFont(Theme.SMALL);
        JPanel text = new JPanel();
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        text.setOpaque(false);
        text.add(titleLabel);
        text.add(subtitleLabel);
        text.add(codeLabel);

        JPanel buttons = new JPanel(new GridBagLayout()); // keeps the buttons centered vertically
        buttons.setOpaque(false);
        var spacing = new java.awt.GridBagConstraints();
        spacing.insets = new Insets(0, 6, 0, 0);
        buttons.add(copyButton, spacing);
        buttons.add(leaveButton, spacing);
        copyButton.addActionListener(e -> copyCode());
        leaveButton.addActionListener(e -> askLeave());

        JPanel header = new JPanel(new BorderLayout(10, 0));
        header.setBackground(Theme.HEADER);
        header.setBorder(new EmptyBorder(10, 16, 10, 12));
        header.add(text, BorderLayout.CENTER);
        header.add(buttons, BorderLayout.EAST);
        return header;
    }

    private JScrollPane messageArea() {
        messageView.setEditable(false);
        messageView.setBackground(Theme.BACKGROUND);
        messageView.setBorder(new EmptyBorder(12, 16, 12, 16));
        JScrollPane scroll = new JScrollPane(messageView);
        scroll.setBorder(null);
        return scroll;
    }

    private JPanel messageBar() {
        JPanel bar = new JPanel(new BorderLayout(8, 6));
        bar.setBackground(Theme.PANEL);
        bar.setBorder(new EmptyBorder(10, 10, 10, 10));
        typingLabel.setFont(Theme.SMALL.deriveFont(Font.ITALIC));
        bar.add(typingLabel, BorderLayout.NORTH);
        bar.add(messageField, BorderLayout.CENTER);
        bar.add(sendButton, BorderLayout.EAST);
        sendButton.addActionListener(e -> submit());
        messageField.addActionListener(e -> submit());
        messageField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                userTyped();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                // deleting text doesn't count as typing
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                // style changes, not used by a plain text field
            }
        });
        return bar;
    }

    /** How each chat looks in the list. */
    private final class ChatCell extends DefaultListCellRenderer {
        ChatCell() {
            Theme.noHtml(this);
        }

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean selected, boolean focused) {
            super.getListCellRendererComponent(list, value, index, selected, focused);
            Conversation c = (Conversation) value;
            boolean isOnline = !c.isGroup() && online.contains(c.target());
            String mark = c.isGroup() ? "#   " : isOnline ? "\u25CF   " : "\u25CB   ";
            setText(mark + c.title + (c.unread > 0 ? "   (" + c.unread + ")" : ""));
            setFont(c.unread > 0 ? Theme.FONT.deriveFont(Font.BOLD) : Theme.FONT);
            setForeground(isOnline && !selected ? Theme.ONLINE : Theme.TEXT);
            setBackground(selected ? Theme.SELECTED : Theme.PANEL);
            setBorder(new EmptyBorder(0, 16, 0, 10));
            return this;
        }
    }

    // ---------- What the person does ----------

    private void askPrivate() {
        String name = ask("Who do you want to message? Enter their name.", "Private chat");
        if (name != null) {
            actions.startPrivate(name);
        }
    }

    private void askGroup() {
        String name = ask("Name your group (up to " + Protocol.MAX_GROUP_NAME_CHARS + " characters).", "New group");
        if (name == null) {
            return;
        }
        if (name.length() > Protocol.MAX_GROUP_NAME_CHARS) {
            showError("Group names can be up to " + Protocol.MAX_GROUP_NAME_CHARS + " characters.");
        } else {
            actions.createGroup(name);
        }
    }

    private void askJoin() {
        String code = ask("Enter the group's invite code.", "Join a group");
        if (code != null) {
            actions.joinGroup(code);
        }
    }

    private void askLeave() {
        if (current != null && current.isGroup()) {
            int choice = JOptionPane.showConfirmDialog(this,
                    "Leave this group? You'll need the invite code to come back.", "Leave group",
                    JOptionPane.YES_NO_OPTION);
            if (choice == JOptionPane.YES_OPTION) {
                actions.leaveGroup(current.target());
            }
        }
    }

    private void copyCode() {
        if (current != null && current.inviteCode != null) {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(current.inviteCode), null);
            showNote(current.id, "Code copied. Anyone with it can join and read new messages, "
                    + "so only share it with people you trust.");
        }
    }

    private void submit() {
        String text = messageField.getText().trim();
        if (current != null && !text.isEmpty() && sendButton.isEnabled() && actions.send(current.id, text)) {
            messageField.setText("");
            lastTypingSent = 0; // so the next message you start typing is announced right away
        }
    }

    /** Called on every key. Only tells the others once every few seconds, not on every letter. */
    private void userTyped() {
        if (current == null || !connected || messageField.getText().isBlank()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!current.id.equals(lastTypingConversation) || now - lastTypingSent >= SEND_TYPING_EVERY_MS) {
            lastTypingConversation = current.id;
            lastTypingSent = now;
            actions.typing(current.id);
        }
    }

    private String ask(String question, String title) {
        String answer = JOptionPane.showInputDialog(this, question, title, JOptionPane.PLAIN_MESSAGE);
        return answer == null || answer.isBlank() ? null : answer.trim();
    }

    // ---------- Things the app can show ----------

    void setMe(String name) {
        myName = name;
        meLabel.setText("Logged in as " + name);
    }

    void addGroup(String groupId, String name, String inviteCode, boolean openIt) {
        Conversation c = conversations.get(key("#" + groupId));
        if (c == null) {
            c = add(new Conversation("#" + groupId, name, inviteCode));
        }
        if (openIt) {
            open(c);

        }
    }

    void removeGroup(String groupId) {
        Conversation c = conversations.remove(key("#" + groupId));
        if (c != null) {
            typing.remove(key(c.id));
            chatList.removeElement(c);
            if (c == current) {
                open(chatList.isEmpty() ? null : chatList.get(0));
            }
        }
    }

    void openPrivate(String name) {
        open(privateChat(name));
    }

    void setMembers(String groupId, List<String> names) {
        Conversation c = conversations.get(key("#" + groupId));
        if (c != null) {
            c.members = names;
            if (c == current) {
                updateHeader();
            }
        }
    }

    void setOnline(List<String> names) {
        online.clear();
        online.addAll(names);
        chatListView.repaint();
        updateHeader();
    }

    void showMessage(String conversation, String sender, String text) {
        Conversation c = find(conversation);
        if (c == null) {
            return;
        }
        boolean mine = sender.equalsIgnoreCase(myName);
        stoppedTyping(c, sender); // their message arrived, so they're done typing
        append(c, LocalTime.now().format(TIME) + "  ", Theme.MUTED, false);
        append(c, sender + "  ", mine ? Theme.ACCENT : Theme.nameColor(sender), true);
        append(c, text + "\n", Theme.TEXT, false);
        arrived(c, true);
    }

    void showTyping(String conversation, String name) {
        if (name.equalsIgnoreCase(myName)) {
            return;
        }
        Conversation c = find(conversation);
        if (c != null) {
            typing.computeIfAbsent(key(c.id), k -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER))
                    .put(name, System.currentTimeMillis());
            updateTyping();
        }
    }

    void showNote(String conversation, String text) {
        line(conversation, text, Theme.MUTED);
    }

    void showWarning(String conversation, String text) {
        line(conversation, text, Theme.WARNING);
    }

    void showError(String text) {
        Theme.showError(this, text);
    }

    void showDisconnected() {
        connected = false;
        online.clear();
        typing.clear();
        privateButton.setEnabled(false);
        groupButton.setEnabled(false);
        joinButton.setEnabled(false);
        open(current);
        subtitleLabel.setText("Disconnected. Restart the app to log in again.");
        subtitleLabel.setForeground(Theme.WARNING);
    }

    /** The open group's invite code, or null. */
    String currentInviteCode() {
        return current == null ? null : current.inviteCode;
    }

    // ---------- Helpers ----------

    private void open(Conversation c) {
        current = c;
        if (c != null) {
            c.unread = 0;
            if (chatListView.getSelectedValue() != c) {
                chatListView.setSelectedValue(c, true);
            }
        }
        StyledDocument document = c == null ? noMessages : c.messages;
        messageView.setDocument(document);
        messageView.setCaretPosition(document.getLength());
        boolean canType = c != null && connected;
        messageField.setEnabled(canType);
        sendButton.setEnabled(canType);
        chatListView.repaint();
        updateHeader();
        updateTyping();
        if (canType) {
            messageField.requestFocusInWindow();
        }
    }

    private void updateHeader() {
        boolean group = current != null && current.isGroup();
        copyButton.setVisible(group);
        leaveButton.setVisible(group);
        codeLabel.setVisible(group);
        subtitleLabel.setForeground(Theme.MUTED);
        if (current == null) {
            titleLabel.setText("No chat open");
            subtitleLabel.setText("Start a private chat, make a group, or join one with a code.");
        } else if (group) {
            titleLabel.setText(current.title);
            subtitleLabel.setText(memberSummary(current.members));
            codeLabel.setText("Invite code: " + current.inviteCode);
        } else {
            String partner = current.target();
            String safety = actions.safetyCode(partner);
            titleLabel.setText(current.title);
            subtitleLabel.setText((online.contains(partner) ? "Online" : "Offline")
                    + (safety == null ? "" : "   \u00B7   Safety code: " + safety));
        }
        subtitleLabel.setToolTipText(group || current == null ? null
                : "Check that your friend sees the same safety code. If it matches, nobody else can read this chat.");
    }

    private void stoppedTyping(Conversation c, String name) {
        Map<String, Long> people = typing.get(key(c.id));
        if (people != null) {
            people.remove(name);
            updateTyping();
        }
    }

    /** Forgets anyone who went quiet, then shows who is typing in the open chat. */
    private void updateTyping() {
        long now = System.currentTimeMillis();
        typing.values().forEach(people -> people.values().removeIf(time -> now - time > SHOW_TYPING_FOR_MS));
        typing.values().removeIf(Map::isEmpty);

        List<String> names = current == null ? List.of()
                : new ArrayList<>(typing.getOrDefault(key(current.id), Map.of()).keySet());
        String text = switch (names.size()) {
            case 0 -> " ";
            case 1 -> names.get(0) + " is typing...";
            case 2 -> names.get(0) + " and " + names.get(1) + " are typing...";
            default -> "Several people are typing...";
        };
        typingLabel.setText(text);
    }

    private String memberSummary(List<String> members) {
        List<String> parts = new ArrayList<>();
        for (String member : members) {
            parts.add(online.contains(member) ? member : member + " (offline)");
        }
        return members.size() + (members.size() == 1 ? " member: " : " members: ") + String.join(", ", parts);
    }

    private void line(String conversation, String text, Color color) {
        Conversation c = find(conversation);
        if (c != null) {
            append(c, text + "\n", color, false);
            arrived(c, false);
        }
    }

    /** Finds a chat. A private chat that doesn't exist yet is created, since someone just messaged you. */
    private Conversation find(String conversation) {
        Conversation c = conversations.get(key(conversation));
        if (c == null && conversation.startsWith("@") && Protocol.isName(conversation.substring(1))) {
            c = privateChat(conversation.substring(1));
        }
        return c;
    }

    private Conversation privateChat(String name) {
        Conversation c = conversations.get(key("@" + name));
        return c != null ? c : add(new Conversation("@" + name, name, null));
    }

    private Conversation add(Conversation c) {
        conversations.put(key(c.id), c);
        chatList.addElement(c);
        return c;
    }

    private void arrived(Conversation c, boolean isMessage) {
        if (c == current) {
            messageView.setCaretPosition(c.messages.getLength());
        } else if (isMessage) {
            c.unread++;
        }
        chatListView.repaint();
    }

    private static void append(Conversation c, String text, Color color, boolean bold) {
        SimpleAttributeSet style = new SimpleAttributeSet();
        StyleConstants.setForeground(style, color);
        StyleConstants.setBold(style, bold);
        StyleConstants.setFontFamily(style, Theme.FONT.getFamily());
        StyleConstants.setFontSize(style, Theme.FONT.getSize());
        try {
            c.messages.insertString(c.messages.getLength(), text, style);
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String key(String conversation) {
        return conversation.toLowerCase(Locale.ROOT);
    }
}
