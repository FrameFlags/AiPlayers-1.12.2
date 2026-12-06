package asd.itamio.aiplayers;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;

/** Durable AI log in logs/aiplayers.log so behavior can be inspected without the console UI. */
public final class BotLog {
    private static File file;

    public static void init(File dataDirectory) {
        File dir = new File(dataDirectory, "logs");
        dir.mkdirs();
        file = new File(dir, "aiplayers.log");
    }

    public static synchronized void log(String message) {
        System.out.println("[AiPlayers] " + message);
        if (file == null) return;
        try (FileWriter writer = new FileWriter(file, true)) {
            writer.write(new SimpleDateFormat("HH:mm:ss").format(new Date()) + " " + message + "\n");
        } catch (IOException ignored) {
        }
    }
}
