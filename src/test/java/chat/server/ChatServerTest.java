package chat.server;

import chat.client.ChatClient;
import chat.client.ChatListener;
import chat.security.Passwords;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ChatServerTest {
    private static final String PASSWORD = "correct horse battery";
    private Path dataFolder;
    private ChatServer server;

    /** Writes down everything a client receives. */
    private static class Recorder implements ChatListener {
        final BlockingQueue<String> events = new LinkedBlockingQueue<>();
        final List<String> seen = Collections.synchronizedList(new ArrayList<>());
        volatile String lastGroupId;
        volatile String lastInviteCode;

        public void onGroup(String id, String name, String code) {
            lastGroupId = id;
            lastInviteCode = code;
            events.add("group " + name);
        }
        public void onGroupLeft(String id) { events.add("left " + id); }
        public void onMembers(String id, List<String> names) { events.add("members " + names); }
        public void onOnline(List<String> names) { events.add("online " + names); }
        public void onKey(String name, boolean found) { events.add((found ? "key " : "no key ") + name); }
        public void onMessage(String conversation, String sender, String text) { events.add(conversation + " " + sender + ": " + text); }
        public void onUnreadable(String conversation, String sender) { events.add(conversation + " unreadable from " + sender); }
        public void onTyping(String conversation, String name) { events.add("typing " + conversation + " " + name); }
        public void onNote(String conversation, String text) { events.add(conversation + " note: " + text); }
        public void onError(String text) { events.add("error: " + text); }
        public void onDisconnected() { events.add("disconnected"); }

        void waitFor(String expected) throws InterruptedException {
            String event;
            while ((event = events.poll(5, TimeUnit.SECONDS)) != null) {
                seen.add(event);
                if (event.equals(expected)) {
                    return;
                }
            }
            fail("Never received: " + expected + "  (got " + seen + ")");
        }

        void neverGot(String text) {
            List<String> all = new ArrayList<>(seen);
            all.addAll(events);
            for (String event : all) {
                assertFalse(event.contains(text), "Should not have received: " + event);
            }
        }
    }

    @BeforeEach
    void startServer() throws IOException {
        dataFolder = Files.createTempDirectory("chat-test");
        server = start();
    }

    private ChatServer start() throws IOException {
        ChatServer s = new ChatServer(0, false, dataFolder); // 0 = any free port
        Thread.ofVirtual().start(s::run);
        return s;
    }

    @AfterEach
    void stopServer() throws IOException {
        server.close();
        try (Stream<Path> files = Files.walk(dataFolder)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }

    private ChatClient register(String name, Recorder recorder) throws Exception {
        ChatClient client = ChatClient.register("localhost", server.port(), name, PASSWORD.toCharArray());
        client.start(recorder);
        return client;
    }

    private ChatClient login(String name, String password) throws Exception {
        return ChatClient.login("localhost", server.port(), name, password.toCharArray());
    }

    @Test
    void createAnAccountThenLogIn() throws Exception {
        register("abou", new Recorder()).close();
        try (ChatClient again = login("ABOU", PASSWORD)) {
            assertEquals("abou", again.name());
        }
        IOException wrong = assertThrows(IOException.class, () -> login("abou", "not my password"));
        assertEquals("Wrong name or password", wrong.getMessage());
        IOException taken = assertThrows(IOException.class,
                () -> ChatClient.register("localhost", server.port(), "Abou", PASSWORD.toCharArray()));
        assertEquals("That name is already taken", taken.getMessage());
    }

    @Test
    void accountsAreSavedWithoutThePassword() throws Exception {
        register("abou", new Recorder()).close();
        String saved = Files.readString(dataFolder.resolve("users.txt"));
        assertTrue(saved.startsWith("abou "));
        assertFalse(saved.contains(PASSWORD));
        assertFalse(saved.contains(Passwords.derive("abou", PASSWORD.toCharArray()).loginKey()));

        server.close();
        server = start(); // the account is still there after a restart
        login("abou", PASSWORD).close();
    }

    @Test
    void tooManyWrongPasswordsLocksTheAccount() throws Exception {
        register("abou", new Recorder()).close();
        for (int i = 0; i < 5; i++) {
            assertThrows(IOException.class, () -> login("abou", "not my password"));
        }
        IOException locked = assertThrows(IOException.class, () -> login("abou", PASSWORD));
        assertTrue(locked.getMessage().startsWith("Too many wrong attempts"));
    }

    @Test
    void privateMessagesOnlyReachThePair() throws Exception {
        Recorder a = new Recorder(), s = new Recorder(), e = new Recorder();
        try (ChatClient abou = register("abou", a); ChatClient sam = register("sam", s);
             ChatClient eve = register("eve", e)) {
            abou.requestKey("SAM");
            a.waitFor("key sam");
            sam.requestKey("abou");
            s.waitFor("key abou");
            assertEquals(abou.safetyCode("sam"), sam.safetyCode("abou"));

            abou.sendPrivate("sam", "just between us");
            s.waitFor("@abou abou: just between us");
            a.waitFor("@sam abou: just between us");

            eve.requestKey("abou"); // anything sent to eve would arrive before this answer
            e.waitFor("key abou");
            e.neverGot("just between us");
        }
    }

    @Test
    void messagesToSomeoneOfflineAreNotDelivered() throws Exception {
        register("sam", new Recorder()).close();
        Recorder a = new Recorder();
        try (ChatClient abou = register("abou", a)) {
            a.waitFor("online [abou]");
            abou.requestKey("sam");
            a.waitFor("key sam");
            abou.sendPrivate("sam", "hello?");
            a.waitFor("@sam note: sam is offline, so this message was not delivered.");
        }
    }

    @Test
    void groupsWorkWithTheirInviteCode() throws Exception {
        Recorder a = new Recorder(), s = new Recorder(), e = new Recorder();
        String id;
        try (ChatClient abou = register("abou", a); ChatClient sam = register("sam", s);
             ChatClient eve = register("eve", e)) {
            abou.createGroup("Study group");
            a.waitFor("group Study group");
            id = a.lastGroupId;

            sam.joinGroup(a.lastInviteCode.toLowerCase()); // codes aren't case sensitive
            s.waitFor("group Study group");
            a.waitFor("members [abou, sam]");
            a.waitFor("#" + id + " note: sam joined the group.");

            sam.sendGroup(id, "hello group");
            a.waitFor("#" + id + " sam: hello group");

            eve.joinGroup(id + "-AAAA-AAAA-AAAA-AAAA"); // right group, wrong secret
            e.waitFor("error: No group with that code.");
            assertThrows(IOException.class, () -> eve.sendGroup(id, "let me in"));
            e.neverGot("hello group");

            sam.leaveGroup(id);
            s.waitFor("left " + id);
            a.waitFor("members [abou]");
        }
        Recorder later = new Recorder();
        try (ChatClient abou = login("abou", PASSWORD)) { // groups are remembered
            abou.start(later);
            later.waitFor("group Study group");
        }
    }

    @Test
    void typingOnlyReachesTheRightPeople() throws Exception {
        Recorder a = new Recorder(), s = new Recorder(), e = new Recorder();
        try (ChatClient abou = register("abou", a); ChatClient sam = register("sam", s);
             ChatClient eve = register("eve", e)) {
            abou.sendTyping("@sam");
            s.waitFor("typing @abou abou");

            abou.createGroup("Study group");
            a.waitFor("group Study group");
            String id = a.lastGroupId;
            sam.joinGroup(a.lastInviteCode);
            s.waitFor("group Study group");
            sam.sendTyping("#" + id);
            a.waitFor("typing #" + id + " sam");

            eve.requestKey("abou"); // anything sent to eve would arrive before this answer
            e.waitFor("key abou");
            e.neverGot("typing");
            s.neverGot("typing #" + id + " sam"); // you don't see your own typing
        }
    }

    @Test
    void hugeLineIsCutOff() throws Exception {
        try (Socket socket = new Socket("localhost", server.port())) {
            socket.setSoTimeout(5000);
            try {
                socket.getOutputStream().write("x".repeat(50_000).getBytes(StandardCharsets.UTF_8));
                while (socket.getInputStream().read() != -1) { } // ends when the server hangs up
            } catch (java.net.SocketTimeoutException e) {
                fail("Server kept the connection open");
            } catch (IOException e) {
                // a reset also means the server hung up
            }
        }
    }
}
