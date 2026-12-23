package chat.ui;

import chat.shared.Protocol;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.util.Arrays;

/** The first screen: log in, or create an account. */
final class LoginScreen extends JPanel {

    /** Called when the form is filled in correctly. */
    interface Submit {
        void submit(boolean createAccount, String host, String name, char[] password);
    }

    final JButton logInTab = Theme.secondaryButton("Log in");
    final JButton createTab = Theme.secondaryButton("Create account");
    final JTextField serverField = Theme.field(new JTextField("localhost"));
    final JTextField nameField = Theme.field(new JTextField());
    final JPasswordField passwordField = Theme.field(new JPasswordField());
    final JPasswordField confirmField = Theme.field(new JPasswordField());
    final JButton submitButton = Theme.button("Log in");
    private final JPanel confirmRow = column();
    private final JLabel status = Theme.label(" ", Theme.WARNING);
    private final Submit action;
    private boolean creating;


    
    LoginScreen(Submit action) {
        super(new GridBagLayout());
        this.action = action;
        setBackground(Theme.BACKGROUND);

        JLabel title = Theme.label("Encrypted Chat", Theme.TEXT);
        title.setFont(Theme.FONT.deriveFont(Font.BOLD, 24f));
        JPanel tabs = new JPanel(new GridLayout(1, 2, 6, 0));
        tabs.setOpaque(false);
        tabs.add(logInTab);
        tabs.add(createTab);

        JLabel hint = Theme.label("At least " + Protocol.MIN_PASSWORD_CHARS
                + " characters. It can't be reset, so remember it.", Theme.MUTED);
        hint.setFont(Theme.SMALL);
        add(confirmRow, Theme.label("Type the password again", Theme.MUTED), 4);
        add(confirmRow, confirmField, 6);
        add(confirmRow, hint, 10);

        JPanel form = new JPanel() {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(360, super.getPreferredSize().height); // fixed width
            }
        };
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setOpaque(false);
        add(form, title, 14);
        add(form, tabs, 18);
        add(form, Theme.label("Server", Theme.MUTED), 4);
        add(form, serverField, 10);
        add(form, Theme.label("Name", Theme.MUTED), 4);
        add(form, nameField, 10);
        add(form, Theme.label("Password", Theme.MUTED), 4);
        add(form, passwordField, 10);
        add(form, confirmRow, 0);
        add(form, status, 8);
        add(form, submitButton, 0);
        add(form);

        logInTab.addActionListener(e -> setMode(false));
        createTab.addActionListener(e -> setMode(true));
        submitButton.addActionListener(e -> submit());
        passwordField.addActionListener(e -> submit());
        confirmField.addActionListener(e -> submit());
        setMode(false);
    }

    private void setMode(boolean create) {
        creating = create;
        confirmRow.setVisible(create);
        submitButton.setText(create ? "Create account" : "Log in");
        Theme.style(logInTab, create ? Theme.FIELD : Theme.ACCENT, create ? Theme.TEXT : Theme.BUTTON_TEXT);
        Theme.style(createTab, create ? Theme.ACCENT : Theme.FIELD, create ? Theme.BUTTON_TEXT : Theme.TEXT);
        status.setText(" ");
        revalidate();
        repaint();
    }

    private void submit() {
        if (!submitButton.isEnabled()) {
            return; // already working
        }
        String name = nameField.getText().trim();
        char[] password = passwordField.getPassword();
        String problem = check(name, password);
        if (problem != null) {
            Arrays.fill(password, '\0');
            status.setText(problem);
            return;
        }
        setBusy(true);
        status.setText(creating ? "Creating your account..." : "Logging in...");
        action.submit(creating, serverField.getText().trim(), name, password);
    }

    /** Returns what's wrong with the form, or null if it's fine. */
    private String check(String name, char[] password) {
        if (!Protocol.isName(name)) {
            return "Name: 1 to 16 letters, numbers or _";
        }
        if (password.length == 0) {
            return "Enter your password";
        }
        if (creating) {
            if (password.length < Protocol.MIN_PASSWORD_CHARS) {
                return "Password: at least " + Protocol.MIN_PASSWORD_CHARS + " characters";
            }
            char[] confirm = confirmField.getPassword();
            boolean same = Arrays.equals(password, confirm);
            Arrays.fill(confirm, '\0');
            if (!same) {
                return "The passwords don't match";
            }
        }
        return null;
    }

    /** Shows what went wrong and lets the person try again. */
    void showError(String reason) {
        status.setText(reason);
        setBusy(false);
    }

    void clearPasswords() {
        passwordField.setText("");
        confirmField.setText("");
    }

    private void setBusy(boolean busy) {
        submitButton.setEnabled(!busy);
        logInTab.setEnabled(!busy);
        createTab.setEnabled(!busy);
    }

    private static JPanel column() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        return panel;
    }

    /** Adds a full-width row, then a gap. */
    private static void add(JPanel column, JComponent row, int gapAfter) {
        row.setAlignmentX(LEFT_ALIGNMENT);
        if (!(row instanceof JPanel)) {
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        }
        column.add(row);
        if (gapAfter > 0) {
            column.add(Box.createVerticalStrut(gapAfter));
        }
    }
}
