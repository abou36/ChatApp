package chat.server;

import chat.security.GroupCode;
import chat.security.Hash;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Saves accounts and groups in two text files, one line each:
 *
 *   users.txt   name salt verifier publicKey encryptedPrivateKey
 *   groups.txt  id encryptedName joinToken member:encryptedSecret member:encryptedSecret ...
 *
 * Nothing here can reveal a password or a message. Only ChatHub uses this class, while holding its lock.
 */
final class DataStore {
    private static final int MAX_ACCOUNTS = 1000;

    record Account(String name, String salt, String verifier, String publicKey, String privateKey) {
        String line() {
            return String.join(" ", name, salt, verifier, publicKey, privateKey);
        }
    }

    static final class Group {
        final String id;
        final String encryptedName;
        final String joinToken;
        // Each member's copy of the group secret, locked with that member's own password.
        final Map<String, String> members = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        Group(String id, String encryptedName, String joinToken) {
            this.id = id;
            this.encryptedName = encryptedName;
            this.joinToken = joinToken;
        }

        String line() {
            StringBuilder line = new StringBuilder(id + " " + encryptedName + " " + joinToken);
            members.forEach((name, secret) -> line.append(' ').append(name).append(':').append(secret));
            return line.toString();
        }
    }

    private final Path usersFile;
    private final Path groupsFile;
    private final Map<String, Account> accounts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, Group> groups = new HashMap<>();
    private final SecureRandom random = new SecureRandom();

    DataStore(Path folder) throws IOException {
        Files.createDirectories(folder);
        usersFile = folder.resolve("users.txt");
        groupsFile = folder.resolve("groups.txt");
        for (String line : readLines(usersFile)) {
            String[] p = line.split(" ");
            if (p.length == 5) {
                accounts.put(p[0], new Account(p[0], p[1], p[2], p[3], p[4]));
            }
        }
        for (String line : readLines(groupsFile)) {
            String[] p = line.split(" ");
            if (p.length >= 3) {
                Group group = new Group(p[0], p[1], p[2]);
                for (int i = 3; i < p.length; i++) {
                    String[] member = p[i].split(":", 2);
                    if (member.length == 2) {
                        group.members.put(member[0], member[1]);
                    }
                }
                groups.put(group.id, group);
            }
        }
    }

    // ---------- Accounts ----------

    Account account(String name) {
        return accounts.get(name);
    }

    /** Returns null if the name is taken or the server is full. */
    Account createAccount(String name, String loginKey, String publicKey, String privateKey) throws IOException {
        if (accounts.containsKey(name) || accounts.size() >= MAX_ACCOUNTS) {
            return null;
        }
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        Account account = new Account(name, encode(salt), encode(verifier(salt, loginKey)), publicKey, privateKey);
        accounts.put(name, account);
        try {
            save(usersFile, accounts.values().stream().map(Account::line).toList());
        } catch (IOException e) {
            accounts.remove(name);
            throw e;
        }
        return account;
    }

    /** Returns the account if the login key is right, otherwise null. */
    Account checkLogin(String name, String loginKey) {
        Account account = accounts.get(name);
        if (account == null) {
            return null;
        }
        byte[] expected = Base64.getDecoder().decode(account.verifier());
        byte[] actual = verifier(Base64.getDecoder().decode(account.salt()), loginKey);
        return MessageDigest.isEqual(expected, actual) ? account : null; // compares in constant time
    }

    /**
     * The stored fingerprint of a login key. A fast hash is enough here, because the login key
     * already came out of the slow password function on the client: anyone who steals the file
     * still has to go through 600,000 rounds for every password they guess.
     */
    private static byte[] verifier(byte[] salt, String loginKey) {
        return Hash.sha256(salt, Base64.getDecoder().decode(loginKey));
    }

    // ---------- Groups ----------

    Group group(String id) {
        return groups.get(id);
    }

    List<Group> groupsOf(String name) {
        return groups.values().stream().filter(g -> g.members.containsKey(name)).toList();
    }

    Group createGroup(String owner, String encryptedName, String joinToken, String encryptedSecret) throws IOException {
        String id;
        do {
            id = GroupCode.newId();
        } while (groups.containsKey(id));
        Group group = new Group(id, encryptedName, joinToken);
        group.members.put(owner, encryptedSecret);
        groups.put(id, group);
        saveGroups();
        return group;
    }

    void addMember(Group group, String name, String encryptedSecret) throws IOException {
        group.members.put(name, encryptedSecret);
        saveGroups();
    }

    /** Groups with nobody left in them are deleted. */
    void removeMember(Group group, String name) throws IOException {
        group.members.remove(name);
        if (group.members.isEmpty()) {
            groups.remove(group.id);
        }
        saveGroups();
    }

    // ---------- Files ----------

    private void saveGroups() throws IOException {
        save(groupsFile, groups.values().stream().map(Group::line).toList());
    }

    /** Writes a new file, then swaps it in, so a crash halfway can't leave a broken file. */
    private static void save(Path file, List<String> lines) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(temporary, lines, StandardCharsets.UTF_8);
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static List<String> readLines(Path file) throws IOException {
        return Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : new ArrayList<>();
    }

    private static String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
