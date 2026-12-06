package asd.itamio.aiplayers;

import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.monster.IMob;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.NonNullList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumFacing;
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
                BotLog.log("action " + a.name + " " + a.args + " -> pos " + bot.entity.getPosition());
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
            moveTo(x, z);
        } else if ("dig".equals(a.name)) {
            BlockPos target = pos(args);
            if (nearHuman(target, 16.0D)) return;
            net.minecraft.block.state.IBlockState before = world.getBlockState(target);
            equipBestTool(p, before);
            boolean ok = p.interactionManager.tryHarvestBlock(target);
            net.minecraft.block.state.IBlockState after = world.getBlockState(target);
            BotLog.log("dig " + target + " " + before.getBlock().getRegistryName()
                    + " ok=" + ok + " changed=" + (before != after));
        } else if ("place".equals(a.name)) {
            BlockPos target = pos(args);
            if (nearHuman(target, 16.0D)) return;
            int slot = args.get("slot").getAsInt();
            placeAt(p, target, slot);
        } else if ("attack".equals(a.name)) {
            int id = args.get("id").getAsInt();
            Entity target = world.getEntityByID(id);
            if (target != null && target != p) attack(p, target);
        } else if ("useItem".equals(a.name)) {
            int slot = args.get("slot").getAsInt();
            if (slot < 0 || slot > 35) return;
            ItemStack stack = p.inventory.getStackInSlot(slot);
            if (stack == null || stack.isEmpty()) return;
            p.inventory.currentItem = slot < 9 ? slot : 0;
            stack.useItemRightClick(world, p, EnumHand.MAIN_HAND);
        } else if ("chat".equals(a.name)) {
            String command = args.get("command").getAsString();
            if (!isAllowedCommand(command)) return;
            MinecraftServer server = world.getMinecraftServer();
            server.getCommandManager().executeCommand(p, command);
        } else if ("say".equals(a.name)) {
            say(p, args.get("message").getAsString());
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
        } else if ("setFightMode".equals(a.name)) {
            String mode = args.get("mode").getAsString().toLowerCase(java.util.Locale.ROOT);
            if (!mode.equals("sword") && !mode.equals("fist") && !mode.equals("auto")) return;
            bot.fightMode = mode;
            BotLog.log(p.getName() + " fight mode = " + mode);
        } else if ("tpTo".equals(a.name)) {
            BotManager.instance().teleportTo(p, args.get("name").getAsString());
        } else if ("tpHere".equals(a.name)) {
            BotManager.instance().bringTo(p, args.get("name").getAsString());
        } else if ("buildShelter".equals(a.name)) {
            buildShelter(p);
        } else if ("collect".equals(a.name)) {
            EntityItem nearest = null;
            double best = Double.MAX_VALUE;
            for (Entity e : world.getEntitiesWithinAABB(EntityItem.class,
                    p.getEntityBoundingBox().grow(12.0D))) {
                double d = e.getDistanceSq(p);
                if (d < best) { best = d; nearest = (EntityItem) e; }
            }
            if (nearest != null) moveTo(nearest.posX, nearest.posZ);
        } else if ("defend".equals(a.name)) {
            autoDefend();
        } else if ("craft".equals(a.name)) {
            craft(args.get("item").getAsString(), args.has("count") ? args.get("count").getAsInt() : 1);
        } else if ("hunt".equals(a.name)) {
            hunt();
        } else if ("cook".equals(a.name)) {
            cook();
        } else if ("survive".equals(a.name)) {
            survivalStep();
        } else if ("wait".equals(a.name)) {
            bot.forward = 0.0F;
            bot.strafe = 0.0F;
        }
    }

    private void moveTo(double x, double z) {
        EntityPlayerMP p = bot.entity;
        double dx = x - p.posX;
        double dz = z - p.posZ;
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < 1.5D) { targetX = null; targetZ = null; return; }
        targetX = x;
        targetZ = z;
        p.rotationYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        p.rotationPitch = 0.0F;
        p.setRotationYawHead(p.rotationYaw);
        bot.forward = 1.0F;
        bot.sprint = dist > 12.0D;
    }

    private void placeAt(EntityPlayerMP p, BlockPos target, int slot) {
        if (slot < 0 || slot > 8) return;
        ItemStack stack = p.inventory.getStackInSlot(slot);
        if (stack == null || stack.isEmpty()) return;
        p.inventory.currentItem = slot;
        p.interactionManager.processRightClickBlock(p, (WorldServer) p.world, stack, EnumHand.MAIN_HAND,
                target, EnumFacing.UP, 0.5F, 1.0F, 0.5F);
    }

    private static void say(EntityPlayerMP p, String message) {
        if (message == null) return;
        if (message.length() > 240) message = message.substring(0, 240);
        ChatHistory.record(p.getName(), message);
        p.world.getMinecraftServer().getPlayerList()
                .sendMessage(new net.minecraft.util.text.TextComponentString("<" + p.getName() + "> " + message));
    }

    /** Sword/fist/auto combat plus retreat-and-eat behavior, called every few ticks. */
    public void autoDefend() {
        EntityPlayerMP p = bot.entity;
        if (p == null || p.isDead) return;
        EntityLivingBase threat = null;
        double best = Double.MAX_VALUE;
        for (Entity e : p.world.getEntitiesWithinAABB(EntityLivingBase.class,
                p.getEntityBoundingBox().grow(12.0D))) {
            if (e == p || !(e instanceof IMob)) continue;
            double d = e.getDistanceSq(p);
            if (d < best) { best = d; threat = (EntityLivingBase) e; }
        }
        if (threat == null) return;
        double dist = Math.sqrt(best);
        if (p.getHealth() < 8.0F && eat(p)) {
            if (dist < 4.0D) moveTo(p.posX - (threat.posX - p.posX), p.posZ - (threat.posZ - p.posZ));
            return;
        }
        if (dist > 3.0D) {
            moveTo(threat.posX, threat.posZ);
        } else {
            attack(p, threat);
            moveTo(threat.posX, threat.posZ);
        }
        BotLog.log(p.getName() + " defending against " + threat.getName() + " dist=" + String.format("%.1f", dist));
    }

    private void attack(EntityPlayerMP p, Entity target) {
        int slot = weaponSlot(p, target);
        if (slot >= 0) p.inventory.currentItem = slot;
        p.attackTargetEntityWithCurrentItem(target);
        p.setSprinting(true);
    }

    private int weaponSlot(EntityPlayerMP p, Entity target) {
        if ("fist".equals(bot.fightMode)) {
            for (int i = 0; i < 9; i++) {
                ItemStack s = p.inventory.getStackInSlot(i);
                if (s == null || s.isEmpty()) return i;
            }
            return -1;
        }
        int bestSword = -1;
        float bestDamage = -1.0F;
        for (int i = 0; i < 9; i++) {
            ItemStack s = p.inventory.getStackInSlot(i);
            if (s != null && !s.isEmpty() && s.getItem() instanceof ItemSword) {
                float dmg = ((ItemSword) s.getItem()).getAttackDamage();
                if (dmg > bestDamage) { bestDamage = dmg; bestSword = i; }
            }
        }
        if ("sword".equals(bot.fightMode) || bestSword >= 0) return bestSword;
        return -1;
    }

    private boolean eat(EntityPlayerMP p) {
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.inventory.getStackInSlot(i);
            if (s != null && !s.isEmpty() && s.getItem() instanceof ItemFood) {
                int hotbar = i < 9 ? i : 0;
                if (i >= 9) p.inventory.setInventorySlotContents(hotbar, s.copy());
                p.inventory.currentItem = hotbar;
                s.useItemRightClick(p.world, p, EnumHand.MAIN_HAND);
                BotLog.log(p.getName() + " ate food for health");
                return true;
            }
        }
        return false;
    }

    /** Places a small 5x5 wall shell from inventory blocks, via normal item placement. */
    private void buildShelter(EntityPlayerMP p) {
        int blockSlot = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack s = p.inventory.getStackInSlot(i);
            if (s != null && !s.isEmpty() && s.getItem() instanceof ItemBlock) {
                blockSlot = i;
                break;
            }
        }
        if (blockSlot < 0) {
            BotLog.log(p.getName() + " buildShelter: no building blocks in hotbar");
            return;
        }
        BlockPos base = p.getPosition();
        int placed = 0;
        for (int layer = 0; layer <= 1 && placed < 18; layer++) {
            for (int dx = -2; dx <= 2 && placed < 18; dx++) {
                for (int dz = -2; dz <= 2 && placed < 18; dz++) {
                    if (Math.abs(dx) != 2 && Math.abs(dz) != 2) continue;
                    if (dx == 2 && dz == 0) continue; // doorway
                    BlockPos target = base.add(dx, layer, dz);
                    ItemStack stack = p.inventory.getStackInSlot(blockSlot);
                    if (stack == null || stack.isEmpty()) break;
                    int before = stack.getCount();
                    placeAt(p, target, blockSlot);
                    if (stack.getCount() < before || stack.isEmpty()) placed++;
                }
            }
        }
        BotLog.log(p.getName() + " buildShelter placed ~" + placed + " blocks");
    }

    private static BlockPos pos(JsonObject args) {
        return new BlockPos(args.get("x").getAsInt(), args.get("y").getAsInt(), args.get("z").getAsInt());
    }

    private boolean nearHuman(BlockPos target, double radius) {
        EntityPlayerMP p = bot.entity;
        for (Entity other : p.world.playerEntities) {
            if (other == p) continue;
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
    private void equipBestTool(EntityPlayerMP p, net.minecraft.block.state.IBlockState state) {
        int best = -1;
        float bestSpeed = 1.0F;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = p.inventory.getStackInSlot(i);
            if (stack == null || stack.isEmpty()) continue;
            float speed = toolSpeed(stack, state);
            if (speed > bestSpeed) { bestSpeed = speed; best = i; }
        }
        if (best >= 0) p.inventory.currentItem = best;
    }

    private int findItemSlot(EntityPlayerMP p, String needle) {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = p.inventory.getStackInSlot(i);
            if (stack == null || stack.isEmpty()) continue;
            String reg = String.valueOf(stack.getItem().getRegistryName()).toLowerCase(java.util.Locale.ROOT);
            String disp = stack.getDisplayName().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
            if (reg.contains(needle) || disp.contains(needle)) return i;
        }
        return -1;
    }

    private boolean hasFood(EntityPlayerMP p) {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = p.inventory.getStackInSlot(i);
            if (stack != null && !stack.isEmpty() && stack.getItem() instanceof ItemFood) return true;
        }
        return false;
    }

    private static boolean outputMatches(ItemStack out, String want) {
        if (out == null || out.isEmpty()) return false;
        String w = want.toLowerCase(java.util.Locale.ROOT);
        String reg = String.valueOf(out.getItem().getRegistryName()).toLowerCase(java.util.Locale.ROOT);
        String disp = out.getDisplayName().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
        return reg.contains(w) || disp.contains(w);
    }

    private int findIngredientSlot(EntityPlayerMP p, Ingredient ingredient, java.util.Map<Integer, Integer> planned) {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = p.inventory.getStackInSlot(i);
            if (stack == null || stack.isEmpty()) continue;
            if (!ingredient.apply(stack)) continue;
            int already = planned.getOrDefault(i, 0);
            if (stack.getCount() > already) return i;
        }
        return -1;
    }

    /** Crafts a named item using the real 3x3 crafting registry. */
    private void craft(String want, int count) {
        EntityPlayerMP p = bot.entity;
        for (int n = 0; n < Math.max(1, Math.min(count, 4)); n++) {
            IRecipe chosen = null;
            java.util.Map<Integer, Integer> planned = null;
            InventoryCrafting grid = null;
            for (IRecipe recipe : recipes()) {
                ItemStack out = recipe.getRecipeOutput();
                if (!outputMatches(out, want)) continue;
                ContainerWorkbench container = new ContainerWorkbench(p.inventory, p.world, p.getPosition());
                InventoryCrafting candidate = container.craftMatrix;
                for (int i = 0; i < candidate.getSizeInventory(); i++) candidate.setInventorySlotContents(i, ItemStack.EMPTY);
                NonNullList<Ingredient> ingredients = recipe.getIngredients();
                java.util.Map<Integer, Integer> used = new java.util.HashMap<Integer, Integer>();
                boolean ok = true;
                for (int i = 0; i < ingredients.size() && i < candidate.getSizeInventory(); i++) {
                    Ingredient ingredient = ingredients.get(i);
                    if (ingredient == Ingredient.EMPTY) continue;
                    int slot = findIngredientSlot(p, ingredient, used);
                    if (slot < 0) { ok = false; break; }
                    candidate.setInventorySlotContents(i, p.inventory.getStackInSlot(slot).copy());
                    used.put(slot, used.getOrDefault(slot, 0) + 1);
                }
                if (!ok || !recipe.matches(candidate, p.world)) continue;
                chosen = recipe;
                planned = used;
                grid = candidate;
                break;
            }
            if (chosen == null) {
                if (craftKnown(p, want)) return;
                BotLog.log(p.getName() + " craft " + want + ": no matching recipe/ingredients");
                return;
            }
            ItemStack result = chosen.getCraftingResult(grid);
            for (java.util.Map.Entry<Integer, Integer> entry : planned.entrySet()) {
                p.inventory.decrStackSize(entry.getKey(), entry.getValue());
            }
            p.inventory.addItemStackToInventory(result.copy());
            for (int i = 0; i < grid.getSizeInventory(); i++) grid.setInventorySlotContents(i, ItemStack.EMPTY);
            BotLog.log(p.getName() + " crafted " + result.getDisplayName() + " x" + result.getCount());
        }
    }

    private void hunt() {
        EntityPlayerMP p = bot.entity;
        EntityAnimal target = null;
        double best = Double.MAX_VALUE;
        for (Entity e : p.world.getEntitiesWithinAABB(EntityAnimal.class, p.getEntityBoundingBox().grow(20.0D))) {
            double d = e.getDistanceSq(p);
            if (d < best) { best = d; target = (EntityAnimal) e; }
        }
        if (target == null) { BotLog.log(p.getName() + " hunt: no animals nearby"); return; }
        if (Math.sqrt(best) > 3.0D) {
            moveTo(target.posX, target.posZ);
        } else {
            attack(p, target);
            BotLog.log(p.getName() + " hunted " + target.getName());
        }
    }

    private void cook() {
        EntityPlayerMP p = bot.entity;
        net.minecraft.world.World world = p.world;
        BlockPos furnacePos = null;
        for (int dx = -6; dx <= 6 && furnacePos == null; dx++)
            for (int dy = -3; dy <= 3 && furnacePos == null; dy++)
                for (int dz = -6; dz <= 6 && furnacePos == null; dz++) {
                    BlockPos pos = p.getPosition().add(dx, dy, dz);
                    if (world.getBlockState(pos).getBlock() == net.minecraft.init.Blocks.FURNACE) furnacePos = pos;
                }
        if (furnacePos == null) {
            int slot = -1;
            for (int i = 0; i < 9; i++) {
                ItemStack s = p.inventory.getStackInSlot(i);
                if (s != null && !s.isEmpty() && s.getItem() == Item.getItemFromBlock(net.minecraft.init.Blocks.FURNACE)) { slot = i; break; }
            }
            if (slot < 0) { BotLog.log(p.getName() + " cook: no furnace"); return; }
            BlockPos target = p.getPosition().add(1, 0, 0);
            placeAt(p, target, slot);
            furnacePos = target;
        }
        net.minecraft.tileentity.TileEntity te = world.getTileEntity(furnacePos);
        if (!(te instanceof TileEntityFurnace)) return;
        TileEntityFurnace furnace = (TileEntityFurnace) te;
        ItemStack output = furnace.getStackInSlot(2);
        if (output != null && !output.isEmpty()) {
            p.inventory.addItemStackToInventory(output.copy());
            furnace.setInventorySlotContents(2, ItemStack.EMPTY);
            BotLog.log(p.getName() + " collected cooked " + output.getDisplayName());
            return;
        }
        if (!furnace.getStackInSlot(0).isEmpty()) return;
        int foodSlot = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.inventory.getStackInSlot(i);
            if (s != null && !s.isEmpty() && s.getItem() instanceof ItemFood) { foodSlot = i; break; }
        }
        int fuelSlot = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.inventory.getStackInSlot(i);
            if (s != null && !s.isEmpty() && TileEntityFurnace.getItemBurnTime(s) > 0 && i != foodSlot) { fuelSlot = i; break; }
        }
        if (foodSlot < 0 || fuelSlot < 0) { BotLog.log(p.getName() + " cook: no food/fuel"); return; }
        furnace.setInventorySlotContents(0, p.inventory.getStackInSlot(foodSlot).copy());
        furnace.setInventorySlotContents(1, p.inventory.getStackInSlot(fuelSlot).copy());
        p.inventory.decrStackSize(foodSlot, 1);
        p.inventory.decrStackSize(fuelSlot, 1);
        BotLog.log(p.getName() + " loaded furnace with food and fuel");
    }

    /** Deterministic progression: wood -> planks -> table -> tools -> stone -> food -> base. */
    public void survivalStep() {
        EntityPlayerMP p = bot.entity;
        if (p.getHealth() < 10.0F && eat(p)) return;
        // Pick up drops from the tree/stone we just broke before doing anything else.
        for (Entity e : p.world.getEntitiesWithinAABB(EntityItem.class, p.getEntityBoundingBox().grow(20.0D))) {
            moveTo(e.posX, e.posZ);
            return;
        }
        if (findItemSlot(p, "log") < 0) { digNearest("log"); return; }
        if (findItemSlot(p, "log") >= 0 && findItemSlot(p, "planks") < 0) { craft("planks", 1); return; }
        if (findItemSlot(p, "planks") >= 0 && findItemSlot(p, "crafting_table") < 0) { craft("crafting_table", 1); return; }
        if (findItemSlot(p, "planks") >= 0 && findItemSlot(p, "stick") < 0) { craft("stick", 1); return; }
        if (findItemSlot(p, "planks") >= 0 && findItemSlot(p, "wooden_pickaxe") < 0) { craft("wooden_pickaxe", 1); return; }
        if (findItemSlot(p, "wooden_pickaxe") >= 0 && findItemSlot(p, "cobblestone") < 0) { digNearest("stone"); return; }
        if (findItemSlot(p, "cobblestone") >= 0 && findItemSlot(p, "stone_pickaxe") < 0) { craft("stone_pickaxe", 1); return; }
        if (findItemSlot(p, "cobblestone") >= 0 && findItemSlot(p, "stone_sword") < 0) { craft("stone_sword", 1); return; }
        BotLog.log(p.getName() + " survival step: logs=" + findItemSlot(p, "log")
                + " planks=" + findItemSlot(p, "planks") + " pick=" + findItemSlot(p, "pickaxe")
                + " cobble=" + findItemSlot(p, "cobblestone") + " food=" + hasFood(p));
        if (!hasFood(p)) { hunt(); return; }
        if (findItemSlot(p, "furnace") >= 0) { cook(); return; }
        buildShelter(p);
    }

    private void digNearest(String blockNeedle) {
        EntityPlayerMP p = bot.entity;
        BlockPos origin = p.getPosition();
        for (int dx = -16; dx <= 16; dx++) {
            for (int dy = -12; dy <= 8; dy++) {
                for (int dz = -16; dz <= 16; dz++) {
                    BlockPos pos = origin.add(dx, dy, dz);
                    String name = String.valueOf(p.world.getBlockState(pos).getBlock().getRegistryName());
                    if (!name.contains(blockNeedle)) continue;
                    if (nearHuman(pos, 16.0D)) continue;
                    moveTo(pos.getX(), pos.getZ());
                    equipBestTool(p, p.world.getBlockState(pos));
                    p.interactionManager.tryHarvestBlock(pos);
                    BotLog.log(p.getName() + " survival dig " + pos + " " + name);
                    return;
                }
            }
        }
        fallbackWander();
    }

    private static float toolSpeed(ItemStack stack, net.minecraft.block.state.IBlockState state) {
        for (String name : new String[] { "getDestroySpeed", "getStrVsBlock", "func_150218_a" }) {
            try {
                java.lang.reflect.Method m = ItemStack.class.getMethod(name, net.minecraft.block.state.IBlockState.class);
                return ((Number) m.invoke(stack, state)).floatValue();
            } catch (Exception ignored) {
            }
        }
        return 1.0F;
    }

    @SuppressWarnings("unchecked")
    private static java.util.List<IRecipe> recipes() {
        for (String name : new String[] { "getRecipes", "func_77594_a" }) {
            try {
                java.lang.reflect.Method m = CraftingManager.class.getMethod(name);
                Object value = m.invoke(null);
                if (value instanceof java.util.List) return (java.util.List<IRecipe>) value;
            } catch (Exception ignored) {
            }
        }
        for (String name : new String[] { "field_193380_a", "RECIPES", "recipes", "instance" }) {
            try {
                java.lang.reflect.Field f = CraftingManager.class.getDeclaredField(name);
                f.setAccessible(true);
                Object value = f.get(null);
                if (value instanceof java.util.List) return (java.util.List<IRecipe>) value;
                if (value instanceof Iterable) {
                    java.util.List<IRecipe> out = new java.util.ArrayList<IRecipe>();
                    for (Object entry : (Iterable<?>) value) {
                        if (entry instanceof IRecipe) out.add((IRecipe) entry);
                    }
                    return out;
                }
            } catch (Exception ignored) {
            }
        }
        BotLog.log("Could not access the crafting recipe list");
        return java.util.Collections.emptyList();
    }

    /** Equivalent vanilla recipes used when the registry match fails (e.g. metadata quirks). */
    private boolean craftKnown(EntityPlayerMP p, String want) {
        String w = want.toLowerCase(java.util.Locale.ROOT);
        if (w.contains("planks")) {
            if (!consume(p, "log")) return false;
            p.inventory.addItemStackToInventory(new ItemStack(net.minecraft.init.Blocks.PLANKS, 4, 0));
            BotLog.log(p.getName() + " crafted planks x4 (known recipe)");
            return true;
        }
        if (w.contains("stick")) {
            if (!consume(p, "planks", 2)) return false;
            p.inventory.addItemStackToInventory(new ItemStack(net.minecraft.init.Items.STICK, 4));
            BotLog.log(p.getName() + " crafted sticks x4 (known recipe)");
            return true;
        }
        if (w.contains("crafting_table")) {
            if (!consume(p, "planks", 4)) return false;
            p.inventory.addItemStackToInventory(new ItemStack(net.minecraft.init.Blocks.CRAFTING_TABLE));
            BotLog.log(p.getName() + " crafted crafting table (known recipe)");
            return true;
        }
        if (w.contains("wooden_pickaxe")) {
            if (!consume(p, "planks", 3) || !consume(p, "stick", 2)) return false;
            p.inventory.addItemStackToInventory(new ItemStack(net.minecraft.init.Items.WOODEN_PICKAXE));
            BotLog.log(p.getName() + " crafted wooden pickaxe (known recipe)");
            return true;
        }
        if (w.contains("furnace")) {
            if (!consume(p, "cobblestone", 8)) return false;
            p.inventory.addItemStackToInventory(new ItemStack(net.minecraft.init.Blocks.FURNACE));
            BotLog.log(p.getName() + " crafted furnace (known recipe)");
            return true;
        }
        if (w.contains("stone_pickaxe")) {
            if (!consume(p, "cobblestone", 3) || !consume(p, "stick", 2)) return false;
            p.inventory.addItemStackToInventory(new ItemStack(net.minecraft.init.Items.STONE_PICKAXE));
            BotLog.log(p.getName() + " crafted stone pickaxe (known recipe)");
            return true;
        }
        if (w.contains("stone_sword")) {
            if (!consume(p, "cobblestone", 2) || !consume(p, "stick", 1)) return false;
            p.inventory.addItemStackToInventory(new ItemStack(net.minecraft.init.Items.STONE_SWORD));
            BotLog.log(p.getName() + " crafted stone sword (known recipe)");
            return true;
        }
        return false;
    }

    private boolean consume(EntityPlayerMP p, String needle) {
        return consume(p, needle, 1);
    }

    private boolean consume(EntityPlayerMP p, String needle, int count) {
        int remaining = count;
        for (int i = 0; i < 36 && remaining > 0; i++) {
            ItemStack stack = p.inventory.getStackInSlot(i);
            if (stack == null || stack.isEmpty()) continue;
            String reg = String.valueOf(stack.getItem().getRegistryName()).toLowerCase(java.util.Locale.ROOT);
            String disp = stack.getDisplayName().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
            if (!reg.contains(needle) && !disp.contains(needle)) continue;
            int take = Math.min(remaining, stack.getCount());
            p.inventory.decrStackSize(i, take);
            remaining -= take;
        }
        return remaining == 0;
    }

}
