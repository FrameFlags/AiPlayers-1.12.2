package asd.itamio.aiplayers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;

/** Configuration stored in config/aiplayers.json. Keys are never stored here. */
public final class AiConfig {
    public String primaryEndpoint = "https://opencode.ai/inference/go/openai/v1/chat/completions";
    public String primaryModel = "subq-savant-1.4-free";
    public String primaryKeyField = "beam";
    public String fallbackEndpoint = "https://integrate.api.nvidia.com/v1/chat/completions";
    public String fallbackModel = "nvidia/nemotron-3.5-lightning-30b-a3b";
    public String fallbackKeyField = "nim";
    public int ticksPerDecision = 40;
    public int maxTokens = 512;
    public int timeoutMs = 15000;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static AiConfig load(File dataDirectory) {
        File config = new File(new File(dataDirectory, "config"), "aiplayers.json");
        AiConfig result;
        if (config.isFile()) {
            try (FileReader reader = new FileReader(config)) {
                result = GSON.fromJson(reader, AiConfig.class);
            } catch (Exception e) {
                result = null;
            }
        } else {
            result = new AiConfig();
            try (FileWriter writer = new FileWriter(config)) {
                GSON.toJson(result, writer);
            } catch (Exception ignored) {
            }
        }
        if (result == null) result = new AiConfig();
        return result;
    }
}
