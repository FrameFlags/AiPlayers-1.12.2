package asd.itamio.aiplayers;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.ITextComponent;

/** Play handler that never times out and never writes to a socket. */
public final class BotNetHandlerPlayServer extends NetHandlerPlayServer {
    public BotNetHandlerPlayServer(MinecraftServer server, NetworkManager manager, EntityPlayerMP player) {
        super(server, manager, player);
    }

    @Override
    public void update() {
        // no keepalive / timeout
    }

    @Override
    public void onDisconnect(ITextComponent reason) {
        // bot lifecycle is controlled by the mod
    }
}
