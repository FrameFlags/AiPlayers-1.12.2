package asd.itamio.aiplayers;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.TextComponentString;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Minimal /tpa, /tpaccept, /tpdeny for humans and AI players. */
public final class TpaCommands {
    private static final Map<UUID, UUID> PENDING = new HashMap<UUID, UUID>();

    private TpaCommands() {
    }

    public static final class Tpa extends CommandBase {
        @Override public String getName() { return "tpa"; }
        @Override public String getUsage(ICommandSender sender) { return "/tpa <player>"; }
        @Override public int getRequiredPermissionLevel() { return 0; }
        @Override public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
            if (!(sender instanceof EntityPlayerMP) || args.length != 1) {
                sender.sendMessage(new TextComponentString(getUsage(sender)));
                return;
            }
            EntityPlayerMP from = (EntityPlayerMP) sender;
            EntityPlayerMP to = server.getPlayerList().getPlayerByUsername(args[0]);
            if (to == null || to == from) {
                sender.sendMessage(new TextComponentString("Player not online."));
                return;
            }
            PENDING.put(to.getUniqueID(), from.getUniqueID());
            to.sendMessage(new TextComponentString(from.getName() + " wants to teleport to you. Use /tpaccept or /tpdeny."));
            from.sendMessage(new TextComponentString("Teleport request sent to " + to.getName() + "."));
        }
    }

    public static final class TpAccept extends CommandBase {
        @Override public String getName() { return "tpaccept"; }
        @Override public String getUsage(ICommandSender sender) { return "/tpaccept"; }
        @Override public int getRequiredPermissionLevel() { return 0; }
        @Override public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
            if (!(sender instanceof EntityPlayerMP)) return;
            EntityPlayerMP to = (EntityPlayerMP) sender;
            UUID fromId = PENDING.remove(to.getUniqueID());
            EntityPlayerMP from = fromId == null ? null : server.getPlayerList().getPlayerByUUID(fromId);
            if (from == null) {
                to.sendMessage(new TextComponentString("No pending teleport request."));
                return;
            }
            from.setPositionAndUpdate(to.posX, to.posY, to.posZ);
            to.sendMessage(new TextComponentString("Accepted teleport from " + from.getName() + "."));
            from.sendMessage(new TextComponentString(to.getName() + " accepted your teleport."));
        }
    }

    public static final class TpDeny extends CommandBase {
        @Override public String getName() { return "tpdeny"; }
        @Override public String getUsage(ICommandSender sender) { return "/tpdeny"; }
        @Override public int getRequiredPermissionLevel() { return 0; }
        @Override public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
            if (!(sender instanceof EntityPlayerMP)) return;
            EntityPlayerMP to = (EntityPlayerMP) sender;
            UUID fromId = PENDING.remove(to.getUniqueID());
            EntityPlayerMP from = fromId == null ? null : server.getPlayerList().getPlayerByUUID(fromId);
            to.sendMessage(new TextComponentString("Teleport request denied."));
            if (from != null) from.sendMessage(new TextComponentString(to.getName() + " denied your teleport."));
        }
    }
}
