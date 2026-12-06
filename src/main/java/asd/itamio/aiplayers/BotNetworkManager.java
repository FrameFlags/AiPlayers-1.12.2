package asd.itamio.aiplayers;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.util.text.ITextComponent;

import java.net.InetSocketAddress;
import java.net.SocketAddress;

/** Local, packet-sinking connection used to join an AI player without a TCP client. */
public final class BotNetworkManager extends NetworkManager {
    private EmbeddedChannel embedded;

    public BotNetworkManager() throws Exception {
        super(EnumPacketDirection.SERVERBOUND);
        EmbeddedChannel channel = new EmbeddedChannel();
        this.embedded = channel;
        channel.pipeline().addLast("aiplayers_sink", this);
        channelActive(channel.pipeline().context(this));
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        super.channelActive(ctx);
    }

    @Override
    public void sendPacket(Packet<?> packet) {
        // All outbound packets are discarded: there is no real client.
    }

    @Override
    public void sendPacket(Packet<?> packet, io.netty.util.concurrent.GenericFutureListener<? extends io.netty.util.concurrent.Future<? super Void>> listener,
                           io.netty.util.concurrent.GenericFutureListener<? extends io.netty.util.concurrent.Future<? super Void>>... listeners) {
        // Discard; never complete listeners that expect a real socket write.
    }

    @Override
    public void closeChannel(ITextComponent message) {
        // Ignore disconnect requests; lifecycle is controlled by /aibot.
    }

    @Override
    public boolean isLocalChannel() {
        return true;
    }

    @Override
    public SocketAddress getRemoteAddress() {
        return new InetSocketAddress("127.0.0.1", 0);
    }

    /** Close the local channel so the server can shut down cleanly. */
    public void shutdown() {
        try {
            if (embedded != null) embedded.close();
        } catch (Exception ignored) {
        }
    }
}
