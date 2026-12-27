package com.finndog.updatebeacon.downloads;

import com.finndog.updatebeacon.UpdateBeacon;
import com.finndog.updatebeacon.core.UpdateSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

public final class HistoryLog {
   private HistoryLog() {
   }

   public static void record(Path serverDir, String action, String modId, String from, String to, UpdateSource source) {
      if (serverDir != null) {
         Path log = serverDir.resolve(".updatebeacon").resolve("history.log");
         String src = source != null ? source.name().toLowerCase() : "unknown";
         String entry = Instant.now() + " " + action + " " + modId + " \"" + from + "\" -> \"" + to + "\" [" + src + "]\n";

         try {
            Files.createDirectories(log.getParent());
            Files.writeString(log, entry, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
         } catch (IOException e) {
            UpdateBeacon.LOGGER.debug("Could not write history log: {}", e.getMessage());
         }
      }
   }
}
