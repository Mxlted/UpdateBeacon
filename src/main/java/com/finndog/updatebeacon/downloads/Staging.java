package com.finndog.updatebeacon.downloads;

import com.finndog.updatebeacon.UpdateBeacon;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class Staging {
   private static final Pattern BACKUP_NAME = Pattern.compile("([^@]+)@(\\d+)@(.+)");

   private Staging() {
   }

   /**
    * Where to keep the jar that an update replaces: {@code <mod id>@<time in ms>@<file name>}. With the mod id, a rollback finds
    * the jar even if the update changed the file name. With the time, it knows the newest one, and no backup overwrites another.
    */
   public static Path backupPath(Path backupDir, StagedUpdate s) {
      return backupDir.resolve(s.modId() + "@" + System.currentTimeMillis() + "@" + s.originalJar().getFileName());
   }

   /** The jar that was replaced last for each mod, by mod id. */
   public static Map<String, Path> latestBackups(Path backupDir) {
      Map<String, Path> latest = new HashMap<>();
      if (Files.isDirectory(backupDir)) {
         try (Stream<Path> files = Files.list(backupDir)) {
            files.sorted().forEach(p -> {
               Matcher name = BACKUP_NAME.matcher(p.getFileName().toString());
               if (name.matches()) {
                  latest.put(name.group(1), p);
               }
            });
         } catch (IOException e) {
            UpdateBeacon.LOGGER.warn("Cannot read backup directory: {}", e.getMessage());
         }
      }

      return latest;
   }

   /** The name that a backed up jar had in the mods folder. */
   public static String originalName(Path backup) {
      return BACKUP_NAME.matcher(backup.getFileName().toString()).replaceFirst("$3");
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
         if (!Files.isRegularFile(s.stagedJar())) {
            UpdateBeacon.LOGGER.warn("The staged file for {} is gone, keeping the installed version", s.modId());
            continue;
         }

         try {
            Path targetJar = s.originalJar().getParent().resolve(s.stagedJar().getFileName());
            Path backup = backupPath(backupDir, s);
            Files.copy(s.originalJar(), backup, StandardCopyOption.REPLACE_EXISTING);

            try {
               Files.deleteIfExists(s.originalJar());
            } catch (IOException e) {
               // On Windows the running server holds the jar open. Nothing was replaced, so there is nothing to roll back to.
               Files.deleteIfExists(backup);
               throw e;
            }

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
