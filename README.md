# Encrypted Chat

A desktop chat app in Java with accounts, private chats and group chats. Everything is encrypted on your computer before it's sent, so the server stores and passes along messages it can't read.

![The app](screenshot.png)

## Features

- **Accounts:** create a name and password once, then log in from any window.
- **Private chats:** only you and the other person can read them, not even the server.
- **Group chats:** making a group gives you an invite code. Anyone with the code can join.
- **Safety codes:** compare a short code with a friend to make sure nobody is listening in.
- **Online status** and unread counts.

## Run it

You need JDK 21 or newer.

1. Run `chat.server.ChatServer`. It prints where it saves accounts (a folder called `EncryptedChatData` in your home folder).
2. Run `chat.ui.ChatApp`, click **Create account**, and pick a name and password.
3. Run `ChatApp` again and create a second account to chat with yourself.

To chat between computers on the same Wi-Fi, run `ChatServer` with the program argument `lan`, then enter that computer's IP address in the Server box. Windows may ask you to allow it through the firewall. Only do this on a network you trust.

## Code layout

Everything is in `src/main/java/chat`, grouped by job:

| Folder | File | Job |
|---|---|---|
| `server` | `ChatServer` | **Run this first.** Accepts connections |
| | `ClientConnection` | Reads one window's requests |
| | `ChatHub` | Logins, who's online, where each message goes |
| | `DataStore` | Saves accounts and groups to files |
| `ui` | `ChatApp` | **Run this second.** The window, connects the screens to the network |
| | `LoginScreen` | Log in and Create account |
| | `ChatScreen` | Chat list, conversation, message box |
| | `Theme` | Colors, fonts and buttons |
| `client` | `ChatClient` | Connects, encrypts and decrypts |
| | `ChatListener` | The events the client reports to the window |
| `security` | `Passwords` | Turns your password into keys |
| | `Identity` | Your key pair for private chats |
| | `GroupCode` | Invite codes and group keys |
| | `CryptoBox` | AES-256-GCM encryption |
| | `Hash` | SHA-256 |
| `shared` | `Protocol` | Message format and limits used by both sides |

## How the security works

**Passwords.** Your password never leaves your computer. The client runs it through PBKDF2 (600,000 rounds) and splits the result into two keys:
- a **login key**, sent to the server to prove who you are. The server stores only a salted hash of it.
- a **vault key**, which never leaves your computer and locks your private key and group codes.

So even someone who steals the server's files can't log in as you or read anything without guessing your password, and each guess is slow.

**Private chats.** Every account has an X25519 key pair. Two people combine their own private key with the other's public key and both end up with the same chat key, without that key ever being sent. Messages are encrypted with AES-256-GCM.

**Groups.** An invite code like `QZVLBM-DZQA-Y5Y6-ML69-YWK9` has two parts. The first 6 characters tell the server which group you mean. The rest is a secret that never reaches the server; the group key is made from it. The server only stores a hash of the secret, so it can check codes without being able to read the group.

**Tampering.** Each message is tied to its sender and conversation. If anyone changes the text, the sender name or which chat it belongs to, decryption fails.

**Server limits.** Five wrong passwords lock an account for a minute. Lines, connections, groups and accounts all have size limits, so one bad client can't take the server down easily. Text that other people write is never shown as HTML.

### Known limits

- **No message history.** Messages only reach people who are online. Nothing is saved.
- **Forgotten passwords can't be reset**, because your keys are locked with it.
- **The server could fake a public key** to read a private chat. Comparing safety codes in person catches this, and the app warns you if someone's code changes.
- **Anyone with a group code can read new group messages**, and members can't be removed.
- **The connection itself isn't encrypted with TLS.** Message content is safe, but someone on the network could see names, who talks to whom, and the login key (which would let them log in as you, though not read your messages).
- **The lockout can be abused** to keep someone locked out by entering wrong passwords on purpose.
- There is no forward secrecy: if your password leaks, recorded messages can be decrypted.

## Tests

Click the beaker icon in VS Code and press Run, or use `mvn test`. They cover the encryption, accounts, lockout, private chats, groups and invite codes.
