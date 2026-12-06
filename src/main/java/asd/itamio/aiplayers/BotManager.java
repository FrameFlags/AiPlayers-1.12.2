package asd.itamio.aiplayers;

import com.google.gson.JsonObject;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.List;

/** Owns the single active AI bot, its decision loop, and respawn handling. */
public final class BotManager {
    private static final BotManager INSTANCE = new BotManager();

    private BotPlayer bot;
    private AiActions actions;
    private LLMController llm;
    private int ticks;
    private int deathCountdown = -1;
    private int emptyDecisions;
    private AiConfig config;

    public static BotManager instance() {
        return INSTANCE;
    }

    public synchronized void spawn(MinecraftServer server, String name) throws Exception {
        if (bot != null && bot.isOnline()) {
            stop(server);
        }
        if (config == null) config = AiConfig.load(server.getDataDirectory());
        bot = BotPlayer.spawn(server, name);
        actions = new AiActions(bot);
        llm = new LLMController(config);
        deathCountdown = -1;
        emptyDecisions = 0;
        ticks = 0;
        // Authenticate through Serverlize's command dispatcher (no client chat packet needed).
        String password = System.getProperty("aiplayers.password", "aibotpass123");
        if (server.getPlayerList().getPlayerByUsername(bot.name) != null) {
            try {
                server.getCommandManager().executeCommand(bot.entity, "register " + password + " " + password);
            } catch (Exception e) {
                System.out.println("[AiPlayers] register command failed: " + e.getClass().getSimpleName());
            }
        }
        // The guard puts new players in spectator/SPECTATOR mode, which can silently deny
        // commands. Complete authentication via Serverlize's public hooks as a fallback.
        try {
            Class<?> events = Class.forName("asd.itamio.serverlize.ServerlizeEvents");
            events.getMethod("markAuthed", EntityPlayerMP.class).invoke(null, bot.entity);
            events.getMethod("toMain", EntityPlayerMP.class).invoke(null, bot.entity);
            System.out.println("[AiPlayers] Authentication completed via Serverlize hooks");
        } catch (Exception e) {
            System.out.println("[AiPlayers] Serverlize auth fallback unavailable: " + e.getClass().getSimpleName());
        }
        System.out.println("[AiPlayers] AI controller active for " + name
                + (llm.hasKey() ? "" : " (no decrypted API key — idle mode: " + SecretStore.lastError() + ")"));
    }

    public synchronized void stop(MinecraftServer server) {
        if (bot == null) return;
        EntityPlayerMP entity = bot.entity;
        if (entity != null) {
            try {
                server.getPlayerList().playerLoggedOut(entity);
            } catch (Exception e) {
                System.out.println("[AiPlayers] Logout cleanup: " + e.getClass().getSimpleName());
            }
            try {
                entity.world.removeEntity(entity);
            } catch (Exception ignored) {
            }
        }
        System.out.println("[AiPlayers] Stopped " + bot.name);
        bot = null;
        actions = null;
        llm = null;
        deathCountdown = -1;
    }

    public synchronized BotPlayer activeBot() {
        return bot;
    }

    public synchronized void killActive() {
        if (bot != null && bot.entity != null) {
            bot.entity.onDeath(net.minecraft.util.DamageSource.GENERIC);
        }
    }

    public synchronized String status() {
        if (bot == null) return "no AI bot active";
        EntityPlayerMP p = bot.entity;
        return bot.name + " pos=(" + p.posX + "," + p.posY + "," + p.posZ + ") dim=" + p.dimension
                + " health=" + p.getHealth() + " key=" + (llm != null && llm.hasKey())
                + " keyError=" + SecretStore.lastError();
    }

    @SubscribeEvent
    public void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null) return;
        ticks++;
        synchronized (this) {
            if (bot == null) return;
            if (!bot.isOnline() || bot.entity.isDead) {
                if (deathCountdown < 0) {
                    deathCountdown = 20;
                    System.out.println("[AiPlayers] " + bot.name + " died; respawning shortly");
                }
                if (deathCountdown-- <= 0) {
                    String name = bot.name;
                    stop(server);
                    try {
                        spawn(server, name);
                    } catch (Exception e) {
                        System.out.println("[AiPlayers] Respawn failed: " + e.getMessage());
                    }
                }
                return;
            }
            actions.applyMovement();
            if (llm != null && ticks % Math.max(20, config.ticksPerDecision) == 0) {
                JsonObject observation = LLMController.observe(bot, ticks);
                List<LLMController.Action> decided = llm.decide(observation);
                actions.apply(decided);
                if (decided.isEmpty()) {
                    emptyDecisions++;
                    if (emptyDecisions >= 3) {
                        actions.fallbackWander();
                        emptyDecisions = 0;
                    }
                } else {
                    emptyDecisions = 0;
                }
                BotLog.log("tick pos=" + bot.entity.getPosition() + " health="
                        + bot.entity.getHealth() + " actions=" + decided.size());
            }
        }
    }
}
