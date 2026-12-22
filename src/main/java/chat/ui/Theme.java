package chat.ui;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;

/** Colors, fonts and styled parts. Change the look of the app here. */
final class Theme {
    static final Color BACKGROUND = new Color(0x1E2430);
    static final Color HEADER = new Color(0x242B3A);
    static final Color PANEL = new Color(0x283042);
    static final Color FIELD = new Color(0x364057);
    static final Color SELECTED = new Color(0x3B4763);
    static final Color TEXT = new Color(0xE8ECF4);
    static final Color MUTED = new Color(0x9AA5BA);
    static final Color ACCENT = new Color(0x5B9DFF);
    static final Color ONLINE = new Color(0x7FD1AE);
    static final Color BUTTON_TEXT = new Color(0x101622);
    static final Color WARNING = new Color(0xFFB454);
    static final Font FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 15);
    static final Font SMALL = FONT.deriveFont(13f);
    static final Font TITLE = FONT.deriveFont(Font.BOLD, 18f);

    private static final Color[] NAME_COLORS = {
            new Color(0x7FD1AE), new Color(0xF2A2C0), new Color(0xC3A6FF), new Color(0xFFD37A), new Color(0x7CC7F2)
    };

    private Theme() {}

    /** The same name always gets the same color. */
    static Color nameColor(String name) {
        return NAME_COLORS[Math.floorMod(name.toLowerCase().hashCode(), NAME_COLORS.length)];
    }

    static JLabel label(String text, Color color) {
        JLabel label = plain(text, color);
        label.setFont(FONT);
        return label;
    }

    /**
     * A label that shows text exactly as written. Swing treats text starting with "<html>" as a web
     * page, so a group called "<html><img src=...>" could make everyone's app load a link.
     * Use this for anything other people typed.
     */
    static JLabel plain(String text, Color color) {
        JLabel label = new JLabel();
        noHtml(label);
        label.setText(text);
        label.setForeground(color);
        return label;
    }

    static void noHtml(JComponent component) {
        component.putClientProperty("html.disable", Boolean.TRUE);
    }

    static void showError(Component parent, String text) {
        JOptionPane.showMessageDialog(parent, plain(text, Color.BLACK), "Encrypted Chat", JOptionPane.WARNING_MESSAGE);
    }

    static <T extends JTextField> T field(T field) {
        field.setFont(FONT);
        field.setBackground(FIELD);
        field.setForeground(TEXT);
        field.setCaretColor(TEXT);
        field.setBorder(new EmptyBorder(6, 10, 6, 10));
        return field;
    }

    static JButton button(String text) {
        return style(new JButton(text), ACCENT, BUTTON_TEXT);
    }

    static JButton secondaryButton(String text) {
        return style(new JButton(text), FIELD, TEXT);
    }

    static JButton style(JButton button, Color background, Color foreground) {
        button.setFont(FONT.deriveFont(Font.BOLD));
        button.setBackground(background);
        button.setForeground(foreground);
        button.setBorder(new EmptyBorder(8, 14, 8, 14));
        button.setFocusPainted(false);
        return button;
    }
}
