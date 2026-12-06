package asd.itamio.aiplayers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.DamageSource;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns all in-server AI players, their async decision loops, roster, and permanent death. */
public final class BotManager {
    private static final BotManager INSTANCE = new BotManager();

    private final Map<String, BotInstance> bots = new LinkedHashMap<String, BotInstance>();
    private final ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "AiPlayers-LLM");
        t.setDaemon(true);
        return t;
    });
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private AiConfig config;
    private File rosterFile;
    private boolean rosterPending;
    private long serverTicks;

    public static final class BotRecord {
        public String name;
        public String parent;
        public String task;
    }

    private final class BotInstance {
        final BotPlayer bot;
        final AiActions actions;
        final LLMController llm;
        final BotMemory memory;
        volatile boolean documenting;
        final Queue<LLMController.Action> decided = new ConcurrentLinkedQueue<LLMController.Action>();
        final String parent;
        String task;
        volatile boolean pending;
        long ticks;
        int emptyDecisions;

        BotInstance(BotPlayer bot, LLMController llm, String parent, String task, java.io.File dataDirectory) {
            this.bot = bot;
            this.actions = new AiActions(bot);
            this.llm = llm;
            this.parent = parent;
            this.task = task;
            this.memory = new BotMemory(bot.name, dataDirectory);
        }
    }

    public static BotManager instance() {
        return INSTANCE;
    }

    public synchronized AiConfig config(MinecraftServer server) {
        if (config == null) config = AiConfig.load(server.getDataDirectory());
        return config;
    }

    private synchronized File roster(MinecraftServer server) {
        if (rosterFile == null) rosterFile = new File(server.getDataDirectory(), "aiplayers_bots.json");
        return rosterFile;
    }

    public synchronized void requestRosterRestore() {
        rosterPending = true;
    }

    public synchronized void loadRoster(MinecraftServer server) {
        if (!bots.isEmpty()) return;
        File file = roster(server);
        if (!file.isFile()) return;
        try (FileReader reader = new FileReader(file)) {
            BotRecord[] records = gson.fromJson(reader, BotRecord[].class);
            if (records == null) return;
            BotLog.log("Restoring " + records.length + " AI bot(s) from roster");
            for (BotRecord record : records) {
                if (record == null || record.name == null) continue;
                try {
                    spawn(server, record.name, record.parent, record.task, false);
                } catch (Exception e) {
                    BotLog.log("Could not restore bot " + record.name + ": " + e.getMessage());
                }
            }
        } catch (Exception e) {
            BotLog.log("Could not read bot roster: " + e.getMessage());
        }
    }

    private synchronized void saveRoster(MinecraftServer server) {
        List<BotRecord> records = new ArrayList<BotRecord>();
        for (BotInstance instance : bots.values()) {
            BotRecord record = new BotRecord();
            record.name = instance.bot.name;
            record.parent = instance.parent;
            record.task = instance.task;
            records.add(record);
        }
        try (FileWriter writer = new FileWriter(roster(server))) {
            gson.toJson(records, writer);
        } catch (Exception e) {
            BotLog.log("Could not save bot roster: " + e.getMessage());
        }
    }

    public synchronized BotPlayer spawn(MinecraftServer server, String name) throws Exception {
        return spawn(server, name, null, null, true);
    }

    public synchronized BotPlayer spawn(MinecraftServer server, String name, String parent, String task, boolean save) throws Exception {
        if (bots.containsKey(name)) {
            BotInstance existing = bots.get(name);
            if (existing.bot.isOnline()) return existing.bot;
            bots.remove(name);
        }
        AiConfig cfg = config(server);
        BotPlayer bot = BotPlayer.spawn(server, name);
        BotInstance instance = new BotInstance(bot, new LLMController(cfg, name, parent, task), parent, task, server.getDataDirectory());
        bots.put(name, instance);
        if (save) saveRoster(server);
        authenticate(server, instance);
        BotLog.log("AI controller active for " + name + (instance.llm.hasKey() ? "" : " (idle: no key)"));
        return bot;
    }

    private void authenticate(MinecraftServer server, BotInstance instance) {
        String password = System.getProperty("aiplayers.password", "aibotpass123");
        try {
            server.getCommandManager().executeCommand(instance.bot.entity,
                    "register " + password + " " + password);
        } catch (Exception e) {
            BotLog.log("register command failed: " + e.getClass().getSimpleName());
        }
        instance.bot.rewire(server);
        if (instance.bot.entity.dimension != 0) {
            try {
                server.getCommandManager().executeCommand(instance.bot.entity, "login " + password);
            } catch (Exception e) {
                BotLog.log("login command failed: " + e.getClass().getSimpleName());
            }
            instance.bot.rewire(server);
        }
        if (instance.bot.entity.dimension != 0) {
            try {
                Class<?> events = Class.forName("asd.itamio.serverlize.ServerlizeEvents");
                events.getMethod("markAuthed", EntityPlayerMP.class).invoke(null, instance.bot.entity);
                events.getMethod("toMain", EntityPlayerMP.class).invoke(null, instance.bot.entity);
                instance.bot.rewire(server);
                BotLog.log("Authentication completed via Serverlize hooks for " + instance.bot.name);
            } catch (Exception e) {
                BotLog.log("Serverlize auth fallback unavailable: " + e.getClass().getSimpleName());
            }
        }
    }

    public synchronized void stop(MinecraftServer server, String name) {
        stop(server, name, true);
    }

    private synchronized void stop(MinecraftServer server, String name, boolean saveRoster) {
        BotInstance instance = bots.remove(name);
        if (instance == null) return;
        EntityPlayerMP entity = instance.bot.entity;
        if (entity != null) {
            try {
                server.getPlayerList().playerLoggedOut(entity);
            } catch (Exception ignored) {
            }
            try {
                entity.world.removeEntity(entity);
            } catch (Exception ignored) {
            }
            try {
                if (instance.bot.connection != null) instance.bot.connection.shutdown();
            } catch (Exception ignored) {
            }
        }
        if (saveRoster) saveRoster(server);
        BotLog.log("Stopped " + name);
    }

    public synchronized void stopAll(MinecraftServer server) {
        // Server shutdown must NOT wipe the roster: living bots are restored on next start.
        for (String name : new ArrayList<String>(bots.keySet())) stop(server, name, false);
    }

    public synchronized String status() {
        if (bots.isEmpty()) return "no AI bots active";
        StringBuilder sb = new StringBuilder();
        for (BotInstance instance : bots.values()) {
            EntityPlayerMP p = instance.bot.entity;
            sb.append(instance.bot.name).append(" pos=(").append((int) p.posX).append(',')
                    .append((int) p.posY).append(',').append((int) p.posZ).append(") dim=")
                    .append(p.dimension).append(" health=").append(p.getHealth())
                    .append(" key=").append(instance.llm.hasKey())
                    .append(instance.parent == null ? "" : " parent=" + instance.parent)
                    .append("; ");
        }
        return sb.toString();
    }

    public synchronized int botCount() {
        return bots.size();
    }

    public synchronized JsonArray teamJson() {
        JsonArray array = new JsonArray();
        for (BotInstance instance : bots.values()) {
            EntityPlayerMP p = instance.bot.entity;
            if (p == null) continue;
            JsonObject o = new JsonObject();
            o.addProperty("name", instance.bot.name);
            o.addProperty("x", (int) p.posX);
            o.addProperty("y", (int) p.posY);
            o.addProperty("z", (int) p.posZ);
            o.addProperty("health", p.getHealth());
            o.addProperty("dim", p.dimension);
            o.addProperty("fightMode", instance.bot.fightMode);
            if (instance.parent != null) o.addProperty("parent", instance.parent);
            if (instance.task != null) o.addProperty("task", instance.task);
            array.add(o);
        }
        return array;
    }

    public synchronized void teleportTo(EntityPlayerMP from, String targetName) {
        MinecraftServer server = from.world.getMinecraftServer();
        EntityPlayerMP target = server.getPlayerList().getPlayerByUsername(targetName);
        if (target == null || target == from) return;
        from.setPositionAndUpdate(target.posX, target.posY, target.posZ);
        from.motionX = 0.0D;
        from.motionY = 0.0D;
        from.motionZ = 0.0D;
        BotLog.log(from.getName() + " teleported to " + targetName);
    }

    public synchronized void bringTo(EntityPlayerMP to, String targetName) {
        MinecraftServer server = to.world.getMinecraftServer();
        EntityPlayerMP target = server.getPlayerList().getPlayerByUsername(targetName);
        if (target == null || target == to) return;
        target.setPositionAndUpdate(to.posX, to.posY, to.posZ);
        target.motionX = 0.0D;
        target.motionY = 0.0D;
        target.motionZ = 0.0D;
        BotLog.log(to.getName() + " brought " + targetName + " to its position");
    }

    public synchronized void tellBot(String name, String message) {
        BotInstance instance = bots.get(name);
        if (instance != null) {
            instance.task = (instance.task == null ? "" : instance.task + "\n") + message;
            instance.llm.setTask(instance.task);
            BotLog.log("Instructed " + name + ": " + message);
        }
    }

    public synchronized BotPlayer activeBot() {
        BotInstance first = bots.values().stream().findFirst().orElse(null);
        return first == null ? null : first.bot;
    }

    public synchronized void killActive() {
        BotInstance first = bots.values().stream().findFirst().orElse(null);
        if (first != null && first.bot.entity != null) {
            first.bot.entity.onDeath(DamageSource.GENERIC);
        }
    }

    @SubscribeEvent
    public void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null) return;
        serverTicks++;
        if (rosterPending && serverTicks >= 100) {
            rosterPending = false;
            loadRoster(server);
        }
        List<BotInstance> snapshot;
        synchronized (this) {
            snapshot = new ArrayList<BotInstance>(bots.values());
        }
        for (BotInstance instance : snapshot) {
            try {
                tick(server, instance);
            } catch (Throwable t) {
                BotLog.log("Tick error for " + instance.bot.name + ": " + t.getClass().getSimpleName());
            }
        }
    }

    private void tick(MinecraftServer server, BotInstance instance) {
        instance.ticks++;
        if (!instance.bot.isOnline() || instance.bot.entity.isDead) {
            synchronized (this) {
                if (bots.get(instance.bot.name) == instance) {
                    BotLog.log(instance.bot.name + " died permanently; removing from roster");
                    bots.remove(instance.bot.name);
                    saveRoster(server);
                }
            }
            return;
        }
        instance.bot.rewire(server);
        instance.actions.applyMovement();
        if (instance.ticks % 10 == 0) instance.actions.autoDefend();

        if (instance.ticks % 6000 == 0 && instance.memory.hasJournal() && !instance.documenting) {
            instance.documenting = true;
            pool.submit(() -> {
                try {
                    instance.memory.document(instance.llm);
                } finally {
                    instance.documenting = false;
                }
            });
        } else if (instance.memory.shouldDocument() && !instance.documenting) {
            instance.documenting = true;
            pool.submit(() -> {
                try {
                    instance.memory.document(instance.llm);
                } finally {
                    instance.documenting = false;
                }
            });
        }
        if (!instance.pending && instance.ticks % Math.max(20, config(server).ticksPerDecision) == 0) {
            instance.llm.setMemory(instance.memory.promptText());
            instance.pending = true;
            final JsonObject observation = LLMController.observe(instance.bot, instance.ticks);
            pool.submit(() -> {
                try {
                    List<LLMController.Action> decided = instance.llm.decide(observation);
                    instance.decided.addAll(decided);
                } catch (Throwable t) {
                    BotLog.log("Decision error for " + instance.bot.name + ": " + t.getClass().getSimpleName());
                } finally {
                    instance.pending = false;
                }
            });
        }

        List<LLMController.Action> actions = new ArrayList<LLMController.Action>();
        LLMController.Action action;
        while ((action = instance.decided.poll()) != null && actions.size() < 6) {
            actions.add(action);
        }
        if (!actions.isEmpty()) {
            instance.emptyDecisions = 0;
            instance.actions.apply(actions);
            instance.memory.record(instance.ticks, actions.toString(),
                    instance.bot.entity.getPosition(), instance.bot.entity.getHealth());
            BotLog.log("tick " + instance.bot.name + " actions=" + actions.size()
                    + " pos=" + instance.bot.entity.getPosition());
        } else {
            instance.emptyDecisions++;
            if (instance.emptyDecisions >= 3) {
                instance.actions.survivalStep();
                instance.memory.record(instance.ticks, "survivalStep",
                        instance.bot.entity.getPosition(), instance.bot.entity.getHealth());
                instance.emptyDecisions = 0;
            }
        }
    }
}
