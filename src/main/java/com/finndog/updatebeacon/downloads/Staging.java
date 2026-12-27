package com.finndog.updatebeacon.downloads;

import com.finndog.updatebeacon.UpdateBeacon;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

public final class Staging {
   private Staging() {
   }

   public static List<StagedUpdate> apply(List<StagedUpdate> staged, Path backupDir, boolean keepBackup) {
      if (staged.isEmpty()) {
         return List.of();
      }

      List<StagedUpdate> applied = new ArrayList<>();

      try {
         Files.createDirectories(backupDir);
      } catch (IOException e) {
         UpdateBeacon.LOGGER.error("Cannot create backup directory: {}", e.getMessage());
         return applied;
      }

      for (StagedUpdate s : staged) {
         try {
            Path targetJar = s.originalJar().getParent().resolve(s.stagedJar().getFileName());
            Path backup = backupDir.resolve(s.originalJar().getFileName());
            Files.copy(s.originalJar(), backup, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(s.originalJar());
            Files.move(s.stagedJar(), targetJar, StandardCopyOption.REPLACE_EXISTING);
            if (!keepBackup) {
               Files.deleteIfExists(backup);
            }

            applied.add(s);
            UpdateBeacon.LOGGER.info("Applied: {} {} -> {}", s.displayName(), s.currentVersion(), s.latestVersion());
         } catch (IOException e) {
            UpdateBeacon.LOGGER.warn("Failed to apply update for {}: {}", s.modId(), e.getMessage());
         }
      }

      return applied;
   }
}
