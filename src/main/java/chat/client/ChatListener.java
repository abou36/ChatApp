package chat.client;

import java.util.List;

/**
 * What the client reports. Called from a background thread when something happens.
 * Conversations are named "@name" for a private chat or "#groupId" for a group.
 */
public interface ChatListener {
    void onGroup(String groupId, String groupName, String inviteCode);
    void onGroupLeft(String groupId);
    void onMembers(String groupId, List<String> names);
    void onOnline(List<String> names);
    void onKey(String name, boolean found);
    void onMessage(String conversation, String sender, String text);
    void onUnreadable(String conversation, String sender);
    void onNote(String conversation, String text);
    void onError(String text);
    void onDisconnected();
}
