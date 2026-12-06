package asd.itamio.aiplayers;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.Deque;

/** Recent shared chat so bots can hear each other and humans. */
public final class ChatHistory {
    private static final Deque<String[]> RECENT = new ArrayDeque<String[]>();

    private ChatHistory() {
    }

    public static synchronized void record(String name, String message) {
        RECENT.addLast(new String[] { name, message });
        while (RECENT.size() > 20) RECENT.removeFirst();
    }

    public static synchronized JsonArray json() {
        JsonArray array = new JsonArray();
        for (String[] entry : RECENT) {
            JsonObject object = new JsonObject();
            object.addProperty("from", entry[0]);
            object.addProperty("message", entry[1]);
            array.add(object);
        }
        return array;
    }
}
