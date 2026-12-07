package asd.itamio.aiplayers;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;

@Mod(modid = "aiplayers", name = "AiPlayers", version = "1.0.28", serverSideOnly = true, acceptableRemoteVersions = "*", acceptedMinecraftVersions = "[1.12.2]")
public class AiPlayersMod {
    @Mod.Instance("aiplayers")
    public static AiPlayersMod instance;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register(BotManager.instance());
        MinecraftForge.EVENT_BUS.register(new ChatEvents());
    }

    @Mod.EventHandler
    public void serverStart(FMLServerStartingEvent event) {
        BotLog.init(net.minecraftforge.fml.common.FMLCommonHandler.instance()
                .getMinecraftServerInstance().getDataDirectory());
        event.registerServerCommand(new CommandAIBot());
        event.registerServerCommand(new TpaCommands.Tpa());
        event.registerServerCommand(new TpaCommands.TpAccept());
        event.registerServerCommand(new TpaCommands.TpDeny());
        BotLog.log("/aibot registered. Use /aibot spawn <name> to join an AI player.");
        BotManager.instance().requestRosterRestore();
    }

    @Mod.EventHandler
    public void serverStarted(net.minecraftforge.fml.common.event.FMLServerStartedEvent event) {
        BotManager.instance().loadRoster(
                net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance());
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        BotManager.instance().stopAll(
                net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance());
    }
}
