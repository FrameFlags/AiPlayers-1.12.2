package asd.itamio.aiplayers;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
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
                String parent = args.length >= 3 ? args[2] : null;
                StringBuilder task = new StringBuilder();
                for (int i = 3; i < args.length; i++) task.append(args[i]).append(' ');
                BotManager.instance().spawn(server, args[1], parent,
                        task.length() == 0 ? null : task.toString().trim(), true);
                sender.sendMessage(new TextComponentString("Spawned AI player " + args[1]
                        + (parent == null ? "" : " under " + parent)));
            } else if ("stop".equals(sub)) {
                if (args.length >= 2) {
                    BotManager.instance().stop(server, args[1]);
                    sender.sendMessage(new TextComponentString("Stopped AI player " + args[1]));
                } else {
                    BotManager.instance().stopAll(server);
                    sender.sendMessage(new TextComponentString("Stopped all AI players"));
                }
            } else if ("status".equals(sub)) {
                sender.sendMessage(new TextComponentString("[AiPlayers] " + BotManager.instance().status()));
            } else if ("tail".equals(sub)) {
                String pattern = args.length >= 2 ? args[1] : "";
                int n = args.length >= 3 ? Integer.parseInt(args[2]) : 30;
                java.util.List<String> lines = java.nio.file.Files.readAllLines(
                        new java.io.File(server.getDataDirectory(), "logs/latest.log").toPath());
                java.util.List<String> hits = new java.util.ArrayList<String>();
                for (String line : lines) {
                    if (pattern.isEmpty() || line.toLowerCase(java.util.Locale.ROOT)
                            .contains(pattern.toLowerCase(java.util.Locale.ROOT))) hits.add(line);
                }
                for (int i = Math.max(0, hits.size() - n); i < hits.size(); i++) {
                    sender.sendMessage(new TextComponentString("[log] " + hits.get(i)));
                }
            } else if ("inv".equals(sub) && args.length >= 2) {
                net.minecraft.entity.player.EntityPlayerMP target =
                        server.getPlayerList().getPlayerByUsername(args[1]);
                if (target == null) {
                    sender.sendMessage(new TextComponentString("No such player " + args[1]));
                    return;
                }
                StringBuilder inv = new StringBuilder();
                for (int i = 0; i < 36; i++) {
                    net.minecraft.item.ItemStack stack = target.inventory.getStackInSlot(i);
                    if (stack != null && !stack.isEmpty()) {
                        inv.append(i).append('=').append(stack.getDisplayName())
                                .append('x').append(stack.getCount()).append(' ');
                    }
                }
                sender.sendMessage(new TextComponentString("[AiPlayers] inv " + args[1] + ": " + inv));
            } else if ("kill".equals(sub)) {
                BotManager.instance().killActive();
                sender.sendMessage(new TextComponentString("Killed the active AI player; it will respawn."));
            } else if ("selftest".equals(sub)) {
                BotPlayer bot = BotManager.instance().activeBot();
                if (bot == null) {
                    sender.sendMessage(new TextComponentString("No AI bot active."));
                    return;
                }
                Class<?> smClass = Class.forName("asd.itamio.serverlize.SpawnManager");
                Object sm = smClass.getMethod("get", MinecraftServer.class).invoke(null, server);
                BlockPos bedPos = bot.entity.getPosition();
                smClass.getMethod("onBedSleep", net.minecraft.entity.player.EntityPlayerMP.class, BlockPos.class)
                        .invoke(sm, bot.entity, bedPos);
                bot.entity.setSpawnPoint(bedPos, false);
                String withBed = (String) smClass.getMethod("describe", net.minecraft.entity.player.EntityPlayerMP.class)
                        .invoke(sm, bot.entity);
                smClass.getMethod("onBedBroken", BlockPos.class).invoke(sm, bedPos);
                String afterBreak = (String) smClass.getMethod("describe", net.minecraft.entity.player.EntityPlayerMP.class)
                        .invoke(sm, bot.entity);
                sender.sendMessage(new TextComponentString("[AiPlayers] withBed: " + withBed));
                sender.sendMessage(new TextComponentString("[AiPlayers] afterBedBreak: " + afterBreak));
                sender.sendMessage(new TextComponentString("[AiPlayers] vanillaSpawnNow: " + bot.entity.getBedLocation()
                        + " forced=" + bot.entity.isSpawnForced()));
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
