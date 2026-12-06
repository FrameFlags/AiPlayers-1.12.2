package asd.itamio.aiplayers;

import net.minecraft.util.math.BlockPos;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Per-bot notes and rolling memory. A 5-minute documentor summarizes the journal,
 * and the journal is summarized early when it reaches half of the context budget.
 */
public final class BotMemory {
    private static final int CONTEXT_LIMIT_CHARS = 64000;
    private static final int HALF_LIMIT_CHARS = CONTEXT_LIMIT_CHARS / 2;
    private static final int PROMPT_TAIL_CHARS = 4000;

    private final String botName;
    private final File file;
    private final StringBuilder journal = new StringBuilder();
    private String summary = "";

    public BotMemory(String botName, File dataDirectory) {
        this.botName = botName;
        File dir = new File(dataDirectory, "aiplayers_memory");
        dir.mkdirs();
        this.file = new File(dir, botName + ".md");
        if (file.isFile()) {
            try {
                String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                summary = text.length() > 8000 ? text.substring(text.length() - 8000) : text;
            } catch (IOException ignored) {
            }
        }
    }

    public synchronized void record(long tick, String actions, BlockPos pos, float health) {
        journal.append("- [").append(tick).append("] ").append(actions)
                .append(" at ").append(pos).append(" hp=").append(health).append('\n');
        if (journal.length() > CONTEXT_LIMIT_CHARS) {
            journal.delete(0, journal.length() - CONTEXT_LIMIT_CHARS);
        }
    }

    public synchronized boolean shouldDocument() {
        return journal.length() > HALF_LIMIT_CHARS;
    }

    public synchronized boolean hasJournal() {
        return journal.length() > 0;
    }

    /** Called off the server thread by the documentor. */
    public void document(LLMController llm) {
        String source;
        synchronized (this) {
            if (journal.length() == 0) return;
            source = journal.toString();
            journal.setLength(0);
        }
        if (source.length() > 24000) source = source.substring(source.length() - 24000);
        String documented = llm.summarize(
                "You are a silent memory documentor for an AI Minecraft player named " + botName
                        + ". Summarize durable progress: resources, tools, builds, fights, failures, and next goals. "
                        + "Write at most 150 words, no speculation, no markdown headings.",
                source);
        if (documented == null || documented.trim().isEmpty()) {
            synchronized (this) {
                journal.insert(0, source);
            }
            return;
        }
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date());
        String entry = "\n## " + stamp + "\n" + documented.trim() + "\n";
        synchronized (this) {
            summary = summary + entry;
        }
        try (FileWriter writer = new FileWriter(file, true)) {
            writer.write(entry);
        } catch (IOException ignored) {
        }
        BotLog.log("Documented memory for " + botName + " (" + documented.length() + " chars)");
    }

    /** Compact memory text injected into the bot's system prompt. */
    public synchronized String promptText() {
        String tail = journal.length() > PROMPT_TAIL_CHARS
                ? journal.substring(journal.length() - PROMPT_TAIL_CHARS) : journal.toString();
        String head = summary.length() > PROMPT_TAIL_CHARS
                ? summary.substring(summary.length() - PROMPT_TAIL_CHARS) : summary;
        return (head + "\nRecent actions:\n" + tail).trim();
    }
}
