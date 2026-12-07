package asd.itamio.aiplayers;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.IMob;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** One bounded OpenAI-compatible tool-call loop; failures never propagate into server ticks. */
public final class LLMController {
    public static final class Action {
        public final String name;
        public final JsonObject args;
        public Action(String name, JsonObject args) { this.name = name; this.args = args; }
    }

    private final AiConfig config;
    private final String primaryKey;
    private final String fallbackKey;
    private final String botName;
    private final String parent;
    private String task;
    private String memory = "";
    private long primaryCooldownUntil;

    public LLMController(AiConfig config, String botName, String parent, String task) {
        this.config = config;
        this.botName = botName;
        this.parent = parent;
        this.task = task;
        this.primaryKey = SecretStore.get(config.primaryKeyField);
        this.fallbackKey = SecretStore.get(config.fallbackKeyField);
    }

    public void setTask(String task) {
        this.task = task;
    }

    public void setMemory(String memory) {
        this.memory = memory == null ? "" : memory;
    }

    public boolean hasKey() {
        return (primaryKey != null && !primaryKey.isEmpty()) || (fallbackKey != null && !fallbackKey.isEmpty());
    }

    public List<Action> decide(JsonObject observation) {
        List<Action> actions = new ArrayList<Action>();
        if (!hasKey()) return actions;
        String system = "You are " + botName + ", an AI player in a shared Minecraft survival world"
                + (parent == null ? "" : " spawned by " + parent)
                + ". " + (task == null ? "" : "Your assigned task: " + task + ". ")
                + "Goal: survive, cooperate with the other AI players, gather wood and food, build a shared fortress, "
                + "farm, defend against mobs, and become rich by trading with /sellhand, /buy and the /shop economy. "
                + "Talk to the other bots with the say tool, coordinate with tellBot, and spawn helpers with spawnBot when needed. "
                + "Survival manual: 1) punch trees to get logs; 2) craft planks, sticks and a crafting table; 3) craft a wooden pickaxe; "
                + "4) mine cobblestone; 5) craft stone pickaxe, stone sword and a furnace; 6) hunt animals for food; "
                + "7) cook food in the furnace using planks or coal as fuel; 8) build a shelter before night; "
                + "9) defend with sword/fist modes when mobs attack; 10) sell loot with /sellhand and buy upgrades with /buy. "
                + (memory.isEmpty() ? "" : " Your memory notes: " + memory)
                + " Use tools only. Never break blocks within 16 blocks of a human player. Never use /op, /give, or teleport other players.";
        JsonObject request = new JsonObject();
        request.addProperty("model", config.primaryModel);
        JsonArray messages = new JsonArray();
        JsonObject sys = new JsonObject();
        sys.addProperty("role", "system");
        sys.addProperty("content", system);
        JsonObject user = new JsonObject();
        user.addProperty("role", "user");
        user.addProperty("content", observation.toString());
        messages.add(sys);
        messages.add(user);
        request.add("messages", messages);
        request.add("tools", tools());
        request.addProperty("max_tokens", config.maxTokens);
        request.addProperty("temperature", 0.2);

        try {
            JsonObject response = null;
            if (System.currentTimeMillis() >= primaryCooldownUntil && primaryKey != null) {
                try {
                    request.addProperty("model", config.primaryModel);
                    response = call(config.primaryEndpoint, primaryKey, request);
                } catch (Exception e) {
                    primaryCooldownUntil = System.currentTimeMillis() + 20000L;
                    BotLog.log("Primary model unavailable; switching to fallback: "
                            + e.getClass().getSimpleName() + ": " + e.getMessage());
                }
            }
            if (response == null && fallbackKey != null) {
                request.addProperty("model", config.fallbackModel);
                response = call(config.fallbackEndpoint, fallbackKey, request);
            }
            if (response == null) return actions;
            JsonArray choices = response.getAsJsonArray("choices");
            if (choices == null || choices.size() == 0) return actions;
            JsonObject message = choices.get(0).getAsJsonObject().getAsJsonObject("message");
            JsonArray calls = message == null ? null : message.getAsJsonArray("tool_calls");
            String finish = choices.get(0).getAsJsonObject().has("finish_reason")
                    ? String.valueOf(choices.get(0).getAsJsonObject().get("finish_reason")) : "?";
            BotLog.log("model=" + request.get("model").getAsString() + " finish=" + finish
                    + " tool_calls=" + (calls == null ? 0 : calls.size()));
            if (calls == null) return actions;
            JsonParser parser = new JsonParser();
            for (JsonElement e : calls) {
                try {
                    JsonObject fn = e.getAsJsonObject().getAsJsonObject("function");
                    String name = fn.get("name").getAsString();
                    JsonObject args = parser.parse(fn.get("arguments").getAsString()).getAsJsonObject();
                    actions.add(new Action(name, args));
                } catch (Exception ignored) {
                }
                if (actions.size() >= 8) break;
            }
        } catch (Exception e) {
            BotLog.log("Model decision failed, idling: "
                    + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        return actions;
    }

    private JsonObject call(String endpoint, String key, JsonObject request) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "application/json");
        // Cloudflare (the quick tunnel) rejects Java's default user agent with 1010.
        conn.setRequestProperty("User-Agent", "curl/8.7.1");
        conn.setRequestProperty("Authorization", "Bearer " + key);
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(config.timeoutMs);
        conn.setDoOutput(true);
        try (OutputStream out = conn.getOutputStream()) {
            out.write(request.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            String detail = "";
            try (java.io.InputStream err = conn.getErrorStream()) {
                if (err != null) {
                    StringBuilder sb = new StringBuilder();
                    java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(err, StandardCharsets.UTF_8));
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    detail = sb.toString();
                    if (detail.length() > 220) detail = detail.substring(0, 220);
                }
            } catch (Exception ignored) {
            }
            throw new IllegalStateException("HTTP " + code + " " + detail);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
        }
        return new JsonParser().parse(sb.toString()).getAsJsonObject();
    }

    private static JsonObject fn(String name, String description, String params) {
        JsonObject obj = new JsonObject();
        obj.addProperty("name", name);
        obj.addProperty("description", description);
        obj.add("parameters", new JsonParser().parse(params).getAsJsonObject());
        JsonObject wrapper = new JsonObject();
        wrapper.addProperty("type", "function");
        wrapper.add("function", obj);
        return wrapper;
    }

    private JsonArray tools() {
        JsonArray a = new JsonArray();
        a.add(fn("moveTo", "Walk toward a block coordinate", "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"number\"},\"z\":{\"type\":\"number\"}},\"required\":[\"x\",\"z\"]}"));
        a.add(fn("dig", "Break one block at a coordinate", "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"integer\"},\"y\":{\"type\":\"integer\"},\"z\":{\"type\":\"integer\"}},\"required\":[\"x\",\"y\",\"z\"]}"));
        a.add(fn("place", "Place inventory slot block at a coordinate", "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"integer\"},\"y\":{\"type\":\"integer\"},\"z\":{\"type\":\"integer\"},\"slot\":{\"type\":\"integer\"}},\"required\":[\"x\",\"y\",\"z\",\"slot\"]}"));
        a.add(fn("attack", "Attack a nearby entity by id", "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"integer\"}},\"required\":[\"id\"]}"));
        a.add(fn("useItem", "Use the item in an inventory slot", "{\"type\":\"object\",\"properties\":{\"slot\":{\"type\":\"integer\"}},\"required\":[\"slot\"]}"));
        a.add(fn("chat", "Run a server command as this player", "{\"type\":\"object\",\"properties\":{\"command\":{\"type\":\"string\"}},\"required\":[\"command\"]}"));
        a.add(fn("wait", "Idle for a number of ticks", "{\"type\":\"object\",\"properties\":{\"ticks\":{\"type\":\"integer\"}},\"required\":[\"ticks\"]}"));
        a.add(fn("say", "Send a chat message to other players and bots", "{\"type\":\"object\",\"properties\":{\"message\":{\"type\":\"string\"}},\"required\":[\"message\"]}"));
        a.add(fn("spawnBot", "Spawn a persistent helper bot with a task", "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},\"task\":{\"type\":\"string\"}},\"required\":[\"name\",\"task\"]}"));
        a.add(fn("tellBot", "Give a new instruction to a bot you spawned", "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},\"message\":{\"type\":\"string\"}},\"required\":[\"name\",\"message\"]}"));
        a.add(fn("setFightMode", "Choose combat style: sword, fist or auto", "{\"type\":\"object\",\"properties\":{\"mode\":{\"type\":\"string\",\"enum\":[\"sword\",\"fist\",\"auto\"]}},\"required\":[\"mode\"]}"));
        a.add(fn("tpTo", "Teleport to another player or bot by name", "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},\"required\":[\"name\"]}"));
        a.add(fn("tpHere", "Bring another player or bot to your position", "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},\"required\":[\"name\"]}"));
        a.add(fn("buildShelter", "Place a small shelter shell from your hotbar blocks", "{\"type\":\"object\",\"properties\":{}}"));
        a.add(fn("collect", "Walk to the nearest dropped item", "{\"type\":\"object\",\"properties\":{}}"));
        a.add(fn("defend", "Scan for and fight the nearest hostile mob", "{\"type\":\"object\",\"properties\":{}}"));
        a.add(fn("craft", "Craft an item from inventory using real recipes", "{\"type\":\"object\",\"properties\":{\"item\":{\"type\":\"string\"},\"count\":{\"type\":\"integer\"}},\"required\":[\"item\"]}"));
        a.add(fn("hunt", "Find and attack an animal for food", "{\"type\":\"object\",\"properties\":{}}"));
        a.add(fn("cook", "Load or collect from a furnace", "{\"type\":\"object\",\"properties\":{}}"));
        a.add(fn("survive", "Run the next survival progression step automatically", "{\"type\":\"object\",\"properties\":{}}"));
        return a;
    }

    /** Structured, bounded view of the bot and its surroundings. */
    public static JsonObject observe(BotPlayer bot, long ticks) {
        EntityPlayerMP p = bot.entity;
        JsonObject o = new JsonObject();
        o.addProperty("tick", ticks);
        o.addProperty("name", p.getName());
        JsonObject pos = new JsonObject();
        pos.addProperty("x", p.posX);
        pos.addProperty("y", p.posY);
        pos.addProperty("z", p.posZ);
        pos.addProperty("dim", p.dimension);
        pos.addProperty("yaw", p.rotationYaw);
        o.add("pos", pos);
        o.addProperty("health", p.getHealth());
        o.addProperty("hunger", p.getFoodStats().getFoodLevel());
        o.addProperty("fightMode", bot.fightMode);
        o.addProperty("task", "survive, cooperate, build a fortress, farm, defend, and grow rich through the shop");
        o.add("team", BotManager.instance().teamJson());
        JsonArray inv = new JsonArray();
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.inventory.getStackInSlot(i);
            if (s == null || s.isEmpty()) continue;
            JsonObject item = new JsonObject();
            item.addProperty("slot", i);
            item.addProperty("id", s.getItem().getRegistryName() == null ? "?" : s.getItem().getRegistryName().toString());
            item.addProperty("count", s.getCount());
            inv.add(item);
        }
        o.add("inventory", inv);

        BlockPos origin = p.getPosition();
        JsonArray blocks = new JsonArray();
        for (int dy = -3; dy <= 3 && blocks.size() < 260; dy++) {
            for (int dx = -8; dx <= 8 && blocks.size() < 260; dx++) {
                for (int dz = -8; dz <= 8 && blocks.size() < 260; dz++) {
                    BlockPos bp = origin.add(dx, dy, dz);
                    JsonObject b = new JsonObject();
                    b.addProperty("x", bp.getX());
                    b.addProperty("y", bp.getY());
                    b.addProperty("z", bp.getZ());
                    net.minecraft.block.state.IBlockState state = p.world.getBlockState(bp);
                    b.addProperty("block", String.valueOf(state.getBlock().getRegistryName()));
                    b.addProperty("solid", state.getMaterial().isSolid());
                    b.addProperty("liquid", state.getMaterial().isLiquid());
                    b.addProperty("hardness", state.getBlockHardness(p.world, bp));
                    blocks.add(b);
                }
            }
        }
        o.add("blocks", blocks);

        JsonArray entities = new JsonArray();
        for (Entity e : p.world.getEntitiesWithinAABB(Entity.class,
                new AxisAlignedBB(origin.add(-16, -8, -16), origin.add(16, 16, 16)))) {
            if (e == p) continue;
            JsonObject en = new JsonObject();
            en.addProperty("id", e.getEntityId());
            en.addProperty("type", e.getName());
            en.addProperty("x", e.posX);
            en.addProperty("y", e.posY);
            en.addProperty("z", e.posZ);
            en.addProperty("dist", Math.round(e.getDistance(p) * 10.0D) / 10.0D);
            en.addProperty("hostile", e instanceof IMob);
            if (e instanceof EntityLivingBase) en.addProperty("health", ((EntityLivingBase) e).getHealth());
            entities.add(en);
            if (entities.size() >= 24) break;
        }
        o.add("entities", entities);
        o.add("chat", ChatHistory.json());
        return o;
    }
    /** One-shot documentation call used by BotMemory (no tools). */
    public String summarize(String system, String user) {
        if (!hasKey()) return "";
        JsonObject request = new JsonObject();
        JsonArray messages = new JsonArray();
        JsonObject sys = new JsonObject();
        sys.addProperty("role", "system");
        sys.addProperty("content", system);
        JsonObject usr = new JsonObject();
        usr.addProperty("role", "user");
        usr.addProperty("content", user);
        messages.add(sys);
        messages.add(usr);
        request.add("messages", messages);
        request.addProperty("max_tokens", 300);
        request.addProperty("temperature", 0.1);
        try {
            JsonObject response = null;
            if (primaryKey != null) {
                try {
                    request.addProperty("model", config.primaryModel);
                    response = call(config.primaryEndpoint, primaryKey, request);
                } catch (Exception e) {
                    BotLog.log("Documentor primary failed: " + e.getClass().getSimpleName());
                }
            }
            if (response == null && fallbackKey != null) {
                request.addProperty("model", config.fallbackModel);
                response = call(config.fallbackEndpoint, fallbackKey, request);
            }
            if (response == null) return "";
            JsonArray choices = response.getAsJsonArray("choices");
            if (choices == null || choices.size() == 0) return "";
            JsonObject message = choices.get(0).getAsJsonObject().getAsJsonObject("message");
            return message == null || !message.has("content") ? "" : message.get("content").getAsString();
        } catch (Exception e) {
            BotLog.log("Documentor failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return "";
        }
    }

}
