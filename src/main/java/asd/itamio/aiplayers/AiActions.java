package asd.itamio.aiplayers;

import com.google.gson.JsonObject;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.util.List;

/** Whitelisted action execution. Every model suggestion is validated here. */
public final class AiActions {
    private final BotPlayer bot;
    private Double targetX;
    private Double targetZ;

    public AiActions(BotPlayer bot) {
        this.bot = bot;
    }

    public void apply(List<LLMController.Action> actions) {
        bot.forward = 0.0F;
        bot.strafe = 0.0F;
        bot.jump = false;
        bot.sprint = false;
        for (LLMController.Action a : actions) {
            try {
                execute(a);
                BotLog.log("action " + a.name + " " + a.args + " -> pos "
                        + bot.entity.getPosition());
            } catch (Exception e) {
                BotLog.log("action " + a.name + " rejected: " + e.getClass().getSimpleName()
                        + ": " + e.getMessage());
            }
        }
    }

    private void execute(LLMController.Action a) {
        JsonObject args = a.args;
        EntityPlayerMP p = bot.entity;
        net.minecraft.world.World world = p.world;
        if ("moveTo".equals(a.name)) {
            double x = args.get("x").getAsDouble();
            double z = args.get("z").getAsDouble();
            double dx = x - p.posX;
            double dz = z - p.posZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 1.5D) { targetX = null; targetZ = null; return; }
            targetX = x;
            targetZ = z;
            p.rotationYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            p.rotationPitch = 0.0F;
            if (p.getEntityId() > 0) p.setRotationYawHead(p.rotationYaw);
            bot.forward = 1.0F;
            bot.sprint = dist > 12.0D;
        } else if ("dig".equals(a.name)) {
            BlockPos target = pos(args);
            if (nearHuman(target, 16.0D)) return;
            p.interactionManager.tryHarvestBlock(target);
        } else if ("place".equals(a.name)) {
            BlockPos target = pos(args);
            if (nearHuman(target, 16.0D)) return;
            int slot = args.get("slot").getAsInt();
            if (slot < 0 || slot > 8) return;
            ItemStack stack = p.inventory.getStackInSlot(slot);
            if (stack == null || stack.isEmpty()) return;
            p.inventory.currentItem = slot;
            p.interactionManager.processRightClickBlock(p, (WorldServer) world, stack, EnumHand.MAIN_HAND,
                    target, net.minecraft.util.EnumFacing.UP, 0.5F, 1.0F, 0.5F);
        } else if ("attack".equals(a.name)) {
            int id = args.get("id").getAsInt();
            Entity target = world.getEntityByID(id);
            if (target != null && target != p) p.attackTargetEntityWithCurrentItem(target);
        } else if ("useItem".equals(a.name)) {
            int slot = args.get("slot").getAsInt();
            if (slot < 0 || slot > 8) return;
            ItemStack stack = p.inventory.getStackInSlot(slot);
            if (stack == null || stack.isEmpty()) return;
            p.inventory.currentItem = slot;
            stack.useItemRightClick(world, p, EnumHand.MAIN_HAND);
        } else if ("chat".equals(a.name)) {
            String command = args.get("command").getAsString();
            if (!isAllowedCommand(command)) return;
            MinecraftServer server = world.getMinecraftServer();
            server.getCommandManager().executeCommand(p, command);
        } else if ("say".equals(a.name)) {
            String message = args.get("message").getAsString();
            if (message.length() > 240) message = message.substring(0, 240);
            ChatHistory.record(p.getName(), message);
            world.getMinecraftServer().getPlayerList()
                    .sendMessage(new net.minecraft.util.text.TextComponentString("<" + p.getName() + "> " + message));
        } else if ("spawnBot".equals(a.name)) {
            String child = args.get("name").getAsString();
            if (!child.matches("[A-Za-z0-9_]{3,16}")) return;
            if (BotManager.instance().botCount() >= 8) return;
            String task = args.get("task").getAsString();
            try {
                BotManager.instance().spawn(world.getMinecraftServer(), child, p.getName(), task, true);
                BotLog.log(p.getName() + " spawned helper " + child + " for: " + task);
            } catch (Exception e) {
                BotLog.log("spawnBot failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        } else if ("tellBot".equals(a.name)) {
            BotManager.instance().tellBot(args.get("name").getAsString(), args.get("message").getAsString());
        } else if ("wait".equals(a.name)) {
            bot.forward = 0.0F;
            bot.strafe = 0.0F;
        }
    }

    private static BlockPos pos(JsonObject args) {
        return new BlockPos(args.get("x").getAsInt(), args.get("y").getAsInt(), args.get("z").getAsInt());
    }

    private boolean nearHuman(BlockPos target, double radius) {
        EntityPlayerMP p = bot.entity;
        for (net.minecraft.entity.Entity other : p.world.playerEntities) {
            if (other == p || !(other instanceof EntityPlayerMP)) continue;
            if (other.getDistanceSq(target) < radius * radius) return true;
        }
        return false;
    }

    private static boolean isAllowedCommand(String command) {
        if (command == null || command.length() > 120) return false;
        String lower = command.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("/")) lower = lower.substring(1);
        if (lower.startsWith("op ") || lower.startsWith("give ") || lower.startsWith("tp ")
                || lower.startsWith("setblock ") || lower.startsWith("kill ") || lower.startsWith("gamerule ")) {
            return false;
        }
        return lower.startsWith("register ") || lower.startsWith("login ") || lower.startsWith("sellhand")
                || lower.startsWith("balance ") || lower.startsWith("bal ") || lower.startsWith("buy ")
                || lower.startsWith("shop") || lower.startsWith("pay ")
                || lower.startsWith("tpa ") || lower.equals("tpaccept") || lower.equals("tpdeny");
    }

    /** Deterministic survival fallback when the model returns no usable tool calls. */
    public void fallbackWander() {
        EntityPlayerMP p = bot.entity;
        bot.forward = 0.25F;
        bot.strafe = 0.0F;
        bot.jump = false;
        p.rotationYaw += (float) ((Math.random() - 0.5D) * 30.0D);
        BlockPos origin = p.getPosition();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -4; dz <= 4; dz++) {
                    BlockPos pos = origin.add(dx, dy, dz);
                    String name = String.valueOf(p.world.getBlockState(pos).getBlock().getRegistryName());
                    if (name.endsWith("_log") || name.endsWith(":log")) {
                        if (!nearHuman(pos, 16.0D)) {
                            p.interactionManager.tryHarvestBlock(pos);
                            BotLog.log("fallback dig " + pos + " " + name);
                        }
                        return;
                    }
                }
            }
        }
    }

    /** Applies movement intent once per tick (1.12.2 already runs player physics server-side). */
    public void applyMovement() {
        EntityPlayerMP p = bot.entity;
        p.moveForward = bot.forward;
        p.moveStrafing = bot.strafe;
        p.moveVertical = 0.0F;
        p.setJumping(bot.jump);
        p.setSprinting(bot.sprint);
        // Collision-aware direct step: the fake player's input fields are not reliably
        // consumed by the vanilla movement path, so apply a small real move each tick.
        double destX = targetX != null ? targetX : p.posX - Math.sin(Math.toRadians(p.rotationYaw)) * 4.0D;
        double destZ = targetZ != null ? targetZ : p.posZ + Math.cos(Math.toRadians(p.rotationYaw)) * 4.0D;
        if (bot.forward != 0.0F || targetX != null) {
            double dx = destX - p.posX;
            double dz = destZ - p.posZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist > 0.35D) {
                double step = Math.min(0.25D, dist);
                p.move(net.minecraft.entity.MoverType.PLAYER, dx / dist * step, 0.0D, dz / dist * step);
            }
        }
    }
}
