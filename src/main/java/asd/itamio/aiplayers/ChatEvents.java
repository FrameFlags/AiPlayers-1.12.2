package asd.itamio.aiplayers;

import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/** Mirrors player chat into the bots' shared short-term memory. */
public final class ChatEvents {
    @SubscribeEvent
    public void onChat(ServerChatEvent event) {
        ChatHistory.record(event.getUsername(), event.getMessage());
    }
}
