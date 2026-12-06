package asd.itamio.aiplayers;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.mojang.authlib.GameProfile;

/** Wrapper around a real EntityPlayerMP joined through a local stub connection. */
public final class BotPlayer {
    public final String name;
    public EntityPlayerMP entity;
    public BotNetworkManager connection;
    public BotNetHandlerPlayServer handler;

    // Movement intent applied each server tick.
    public float forward;
    public float strafe;
    public boolean jump;
    public boolean sprint;
    public String fightMode = "auto";

    private BotPlayer(String name) {
        this.name = name;
    }

    public static BotPlayer spawn(MinecraftServer server, String name) throws Exception {
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException("Bot name required");
        name = name.trim();
        if (server.getPlayerList().getPlayerByUsername(name) != null) {
            throw new IllegalStateException("A player named " + name + " is already online");
        }
        UUID uuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        GameProfile profile = new GameProfile(uuid, name);
        WorldServer world = server.getWorld(0);
        BlockPos spawn = world.getSpawnPoint();

        BotPlayer bot = new BotPlayer(name);
        bot.entity = new EntityPlayerMP(server, world, profile, new PlayerInteractionManager(world));
        // Do not call setPositionAndUpdate here: it sends a packet through player.connection,
        // which the vanilla join path has not assigned yet.
        bot.entity.setLocationAndAngles(spawn.getX() + 0.5D, spawn.getY() + 1.0D, spawn.getZ() + 0.5D, 0.0F, 0.0F);
        bot.connection = new BotNetworkManager();
        bot.handler = new BotNetHandlerPlayServer(server, bot.connection, bot.entity);

        // Forge-patched join path: adds the entity, fires login events, and broadcasts the tab-list ADD_PLAYER.
        server.getPlayerList().initializeConnectionToPlayer(bot.connection, bot.entity, bot.handler);
        bot.entity.setGameType(GameType.SURVIVAL);
        System.out.println("[AiPlayers] Joined " + name + " as a real in-server player (uuid=" + uuid + ")");
        return bot;
    }

    /** changeDimension/respawn can replace the EntityPlayerMP instance; follow the live one. */
    public void rewire(MinecraftServer server) {
        EntityPlayerMP live = server.getPlayerList().getPlayerByUsername(name);
        if (live != null && live != entity) {
            entity = live;
            if (live.connection instanceof BotNetHandlerPlayServer) {
                handler = (BotNetHandlerPlayServer) live.connection;
            }
        }
    }

    public boolean isOnline() {
        return entity != null && !entity.isDead;
    }
}
