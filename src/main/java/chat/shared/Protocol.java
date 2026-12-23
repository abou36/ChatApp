package chat.shared;

import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

/**
 * Rules the client and server share. Every message is one line of text, with parts separated by spaces.
 * Anything secret is encrypted on the client first, so the server only stores and forwards base64 data.
 *
 * First line a client sends:
 *   REGISTER name loginKey publicKey encryptedPrivateKey     create an account
 *   LOGIN name loginKey                                      log in
 *   server answers   WELCOME name publicKey encryptedPrivateKey   or   ERROR reason
 *
 * After logging in, client -> server:
 *   KEY name                                       ask for someone's public key
 *   DM name encryptedText                          private message
 *   GMSG groupId encryptedText                     group message
 *   CREATE_GROUP encryptedName joinToken encryptedSecret
 *   JOIN_GROUP groupId joinToken encryptedSecret
 *   LEAVE_GROUP groupId
 *   TYPING @name   or   TYPING #groupId        you are typing in that chat
 *
 * Server -> client:
 *   GROUP groupId encryptedName encryptedSecret    a group you are in
 *   LEFT groupId                                   you left a group
 *   MEMBERS groupId name1,name2
 *   ONLINE name1,name2
 *   KEY name publicKey   or   NOKEY name
 *   DM from to otherPersonsPublicKey encryptedText
 *   GMSG groupId from encryptedText
 *   TYPING @name name   or   TYPING #groupId name   someone is typing
 *   NOTE @name text   or   NOTE #groupId text      a notice about one conversation
 *   ERROR reason
 */
public final class Protocol {
    public static final int DEFAULT_PORT = 5000;
    public static final int MAX_MESSAGE_CHARS = 2000;
    public static final int MAX_LINE_CHARS = 16_000;
    public static final int MIN_PASSWORD_CHARS = 10;
    public static final int MAX_GROUP_NAME_CHARS = 30;
    public static final String NAME_PATTERN = "[A-Za-z0-9_]{1,16}";

    private Protocol() {}

    public static boolean isName(String text) {
        return text != null && text.matches(NAME_PATTERN);
    }

    /** True if the text is base64 (letters, digits, + / =) and not too long. */
    public static boolean isData(String text, int maxChars) {
        if (text == null || text.isEmpty() || text.length() > maxChars) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '+' || c == '/' || c == '=';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /**
     * Like BufferedReader.readLine(), but gives up on huge lines.
     * Without a limit, an attacker could send one endless line and fill the memory.
     */
    public static String readLine(Reader in) throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                return line.toString();
            }
            if (line.length() >= MAX_LINE_CHARS) {
                throw new IOException("Line too long");
            }
            line.append((char) c);
        }
        return null; // connection closed
    }

    public static void writeLine(OutputStream out, String line) throws IOException {
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
