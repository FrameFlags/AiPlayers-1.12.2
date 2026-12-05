package asd.itamio.aiplayers;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.TextComponentString;

/** Console command: /aibot spawn|stop|status [name]. */
public final class CommandAIBot extends CommandBase {
    @Override
    public String getName() {
        return "aibot";
    }

    @Override
    public String getUsage(ICommandSender sender) {
        return "/aibot <spawn|stop|status> [name]";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 2;
    }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(new TextComponentString(getUsage(sender)));
            return;
        }
        String sub = args[0].toLowerCase(java.util.Locale.ROOT);
        try {
            if ("spawn".equals(sub) && args.length >= 2) {
                BotManager.instance().spawn(server, args[1]);
                sender.sendMessage(new TextComponentString("Spawned AI player " + args[1]));
            } else if ("stop".equals(sub)) {
                BotManager.instance().stop(server);
                sender.sendMessage(new TextComponentString("AI player stopped"));
            } else if ("status".equals(sub)) {
                sender.sendMessage(new TextComponentString("[AiPlayers] " + BotManager.instance().status()));
            } else {
                sender.sendMessage(new TextComponentString(getUsage(sender)));
            }
        } catch (Exception e) {
            e.printStackTrace();
            StringBuilder where = new StringBuilder();
            StackTraceElement[] frames = e.getStackTrace();
            for (int i = 0; i < Math.min(4, frames.length); i++) where.append(" @ ").append(frames[i].toString());
            sender.sendMessage(new TextComponentString("[AiPlayers] Error "
                    + e.getClass().getName() + ": " + e.getMessage() + where));
        }
    }
}
