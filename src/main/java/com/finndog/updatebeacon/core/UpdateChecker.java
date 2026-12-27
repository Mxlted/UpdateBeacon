package com.finndog.updatebeacon.core;

import com.finndog.updatebeacon.UpdateBeacon;
import com.finndog.updatebeacon.config.UpdateBeaconConfig;
import com.finndog.updatebeacon.downloads.Downloader;
import com.finndog.updatebeacon.downloads.HistoryLog;
import com.finndog.updatebeacon.downloads.StagedUpdate;
import com.finndog.updatebeacon.downloads.Staging;
import com.finndog.updatebeacon.downloads.WindowsApplyScript;
import com.finndog.updatebeacon.notifications.ChatNotifier;
import com.finndog.updatebeacon.notifications.ConsoleNotifier;
import com.finndog.updatebeacon.notifications.Notifier;
import com.finndog.updatebeacon.notifications.WebhookNotifier;
import com.finndog.updatebeacon.util.HashUtil;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class UpdateChecker {
   private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");
   private final ModEnumerator enumerator;
   private final UpdateBeaconConfig config;
   private final String gameVersion;
   private final List<Notifier> notifiers;
   private final Path serverDir;
   private final Path configDir;
   private final Downloader downloader;
   private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
      Thread t = new Thread(r, "updatebeacon-checker");
      t.setDaemon(true);
      return t;
   });
   private volatile List<UpdateInfo> lastResult = List.of();
   private volatile List<InstalledMod> lastEnumerated = List.of();
   private volatile List<StagedUpdate> lastStagedUpdates = List.of();
   private volatile boolean pendingApply = false;
   private volatile Map<String, ModrinthClient.VersionData> lastMrScan = Map.of();

   public UpdateChecker(
      ModEnumerator enumerator, UpdateBeaconConfig config, String gameVersion, Supplier<ChatNotifier> chatNotifierFactory, Path serverDir, Path configDir
   ) {
      this.enumerator = enumerator;
      this.config = config;
      this.gameVersion = gameVersion;
      this.serverDir = serverDir;
      this.configDir = configDir;
      this.downloader = new Downloader();
      this.notifiers = this.buildNotifiers(config, chatNotifierFactory);
   }

   private List<Notifier> buildNotifiers(UpdateBeaconConfig cfg, Supplier<ChatNotifier> chatFactory) {
      List<Notifier> list = new ArrayList<>();
      list.add(new ConsoleNotifier(cfg));
      list.add(chatFactory.get());
      list.add(new WebhookNotifier(cfg));
      return list;
   }

   public void runAsync() {
      this.executor.submit(() -> {
         try {
            this.run(true);
         } catch (Exception e) {
            UpdateBeacon.LOGGER.error("Update check failed", e);
         }
      });
   }

   public void runAsync(Consumer<List<UpdateInfo>> onComplete) {
      this.executor.submit(() -> {
         try {
            this.run(false);
         } catch (Exception e) {
            UpdateBeacon.LOGGER.error("Update check failed", e);
         } finally {
            if (onComplete != null) {
               onComplete.accept(this.lastResult);
            }
         }
      });
   }

   public void downloadAsync(Consumer<List<StagedUpdate>> onComplete) {
      this.executor
         .submit(
            () -> {
               try {
                  if (this.lastResult.isEmpty()) {
                     this.run(false);
                  }

                  if (!this.lastResult.isEmpty()) {
                     List<StagedUpdate> staged = this.downloader.download(this.lastResult, this.stageDir(), this.config.downloadAllowedModIds());

                     for (StagedUpdate s : staged) {
                        HistoryLog.record(
                           this.serverDir,
                           "DOWNLOADED",
                           s.modId(),
                           s.currentVersion(),
                           s.latestVersion(),
                           this.lastResult.stream().filter(u -> u.modId().equals(s.modId())).findFirst().map(UpdateInfo::source).orElse(UpdateSource.MODRINTH)
                        );
                     }

                     this.lastStagedUpdates = staged;
                     if (!staged.isEmpty()) {
                        this.pendingApply = true;
                     }

                     return;
                  }

                  if (onComplete != null) {
                     onComplete.accept(List.of());
                  }
               } catch (Exception e) {
                  UpdateBeacon.LOGGER.error("Download failed", e);
                  return;
               } finally {
                  if (onComplete != null) {
                     onComplete.accept(this.lastStagedUpdates);
                  }
               }
            }
         );
   }

   public void scanAsync(Consumer<Map<String, ModrinthClient.VersionData>> onComplete) {
      this.executor.submit(() -> {
         if (onComplete != null) {
            onComplete.accept(this.lastMrScan);
         }
      });
   }

   private void run(boolean fireNotifiers) throws Exception {
      List<InstalledMod> installed = this.enumerator.enumerate();
      List<InstalledMod> hashed = this.computeHashes(installed);
      this.lastEnumerated = hashed;
      if (hashed.isEmpty()) {
         UpdateBeacon.LOGGER.info("No hashable mods found to check.");
      } else {
         List<InstalledMod> filtered = hashed.stream()
            .filter(m -> !this.config.ignoredModIds().contains(m.modId()))
            .filter(m -> !this.config.modPins().containsKey(m.modId()))
            .toList();
         ModrinthClient modrinth = new ModrinthClient(this.enumerator.loaderName(), this.gameVersion);
         Map<String, ModrinthClient.VersionData> mrLatest = modrinth.checkUpdates(hashed);
         this.lastMrScan = mrLatest;
         List<UpdateInfo> updates = new ArrayList<>(modrinth.buildUpdateList(filtered, mrLatest));
         updates.removeIf(u -> {
            String policy = this.config.modChannels().get(u.modId());
            return policy != null && !channelAccepted(u.versionType(), policy);
         });

         for (UpdateInfo u : updates) {
            if (!u.unsatisfiedDeps().isEmpty()) {
               UpdateBeacon.LOGGER.warn("Update {} {} requires missing deps: {}", u.modId(), u.latestVersion(), u.unsatisfiedDeps());
            }

            HistoryLog.record(this.serverDir, "DETECTED", u.modId(), u.currentVersion(), u.latestVersion(), u.source());
         }

         this.lastResult = updates;
         if (this.serverDir != null && this.config.autoDownload() && !updates.isEmpty()) {
            List<StagedUpdate> staged = this.downloader.download(updates, this.stageDir(), this.config.downloadAllowedModIds());

            for (StagedUpdate s : staged) {
               HistoryLog.record(
                  this.serverDir,
                  "DOWNLOADED",
                  s.modId(),
                  s.currentVersion(),
                  s.latestVersion(),
                  updates.stream().filter(u -> u.modId().equals(s.modId())).findFirst().map(UpdateInfo::source).orElse(UpdateSource.MODRINTH)
               );
            }

            this.lastStagedUpdates = staged;
            if (!staged.isEmpty()) {
               this.pendingApply = true;
            }
         }

         if (fireNotifiers) {
            if (!updates.isEmpty() || !this.config.quietWhenNoUpdates()) {
               for (Notifier n : this.notifiers) {
                  if (n.enabled()) {
                     try {
                        n.notify(updates);
                     } catch (Exception e) {
                        UpdateBeacon.LOGGER.warn("Notifier {} failed: {}", n.getClass().getSimpleName(), e.getMessage());
                     }
                  }
               }
            }
         }
      }
   }

   public void applyStaged() {
      if (this.serverDir != null && !this.lastStagedUpdates.isEmpty()) {
         if (WINDOWS) {
            int count = this.lastStagedUpdates.size();

            try {
               this.applyAfterExit(null);
               UpdateBeacon.LOGGER.info("{} staged update(s) will be installed once the server has stopped.", count);
            } catch (IOException e) {
               UpdateBeacon.LOGGER.warn("Could not start the script that installs staged updates: {}", e.getMessage());
            }

            return;
         }

         List<StagedUpdate> applied = Staging.apply(this.lastStagedUpdates, this.backupDir(), this.config.downloadBackup());

         for (StagedUpdate s : applied) {
            HistoryLog.record(
               this.serverDir,
               "APPLIED",
               s.modId(),
               s.currentVersion(),
               s.latestVersion(),
               this.lastResult.stream().filter(u -> u.modId().equals(s.modId())).findFirst().map(UpdateInfo::source).orElse(UpdateSource.MODRINTH)
            );
         }

         UpdateBeacon.LOGGER.info("Applied {} update(s) to mods folder.", applied.size());
         this.lastStagedUpdates = List.of();
         this.pendingApply = false;
      }
   }

   /** Windows only: hands the staged jars to a script that installs them after the server process has ended. */
   public void applyAfterExit(Path startScript) throws IOException {
      Path dir = this.serverDir.toAbsolutePath().normalize();
      WindowsApplyScript.start(dir, this.lastStagedUpdates, this.backupDir(), this.config.downloadBackup(), startScript);
      this.lastStagedUpdates = List.of();
      this.pendingApply = false;
   }

   public boolean rollback(String modId) {
      if (this.serverDir == null) {
         return false;
      }

      InstalledMod mod = this.enumerator.enumerate().stream().filter(m -> m.modId().equals(modId)).findFirst().orElse(null);
      if (mod != null && mod.jarPath() != null) {
         Path backup = Staging.latestBackups(this.backupDir()).get(modId);
         if (backup == null) {
            return false;
         }

         Path stagedJar = this.stageDir().resolve(Staging.originalName(backup));

         try {
            Files.createDirectories(this.stageDir());
            Files.copy(backup, stagedJar, StandardCopyOption.REPLACE_EXISTING);
         } catch (IOException e) {
            UpdateBeacon.LOGGER.warn("Failed to stage rollback for {}: {}", modId, e.getMessage());
            return false;
         }

         StagedUpdate rollbackUpdate = new StagedUpdate(modId, mod.displayName(), mod.version(), "previous", stagedJar, mod.jarPath());
         List<StagedUpdate> newStaged = new ArrayList<>(this.lastStagedUpdates);
         newStaged.removeIf(s -> s.modId().equals(modId));
         newStaged.add(rollbackUpdate);
         this.lastStagedUpdates = newStaged;
         this.pendingApply = true;
         HistoryLog.record(this.serverDir, "ROLLBACK_STAGED", modId, mod.version(), "previous", null);
         return true;
      } else {
         return false;
      }
   }

   public void addIgnore(String modId) {
      this.config.addIgnoredMod(modId);
      if (this.configDir != null) {
         this.config.saveIgnoreList(this.configDir);
      }
   }

   public void removeIgnore(String modId) {
      this.config.removeIgnoredMod(modId);
      if (this.configDir != null) {
         this.config.saveIgnoreList(this.configDir);
      }
   }

   public void pinMod(String modId, String version) {
      this.config.pinMod(modId, version);
      if (this.configDir != null) {
         this.config.savePins(this.configDir);
      }
   }

   public void unpinMod(String modId) {
      this.config.unpinMod(modId);
      if (this.configDir != null) {
         this.config.savePins(this.configDir);
      }
   }

   public void setChannel(String modId, String channel) {
      this.config.setModChannel(modId, channel);
      if (this.configDir != null) {
         this.config.saveModChannels(this.configDir);
      }
   }

   public void clearChannel(String modId) {
      this.config.clearModChannel(modId);
      if (this.configDir != null) {
         this.config.saveModChannels(this.configDir);
      }
   }

   public List<String> getAvailableRollbacks() {
      if (this.serverDir == null) {
         return List.of();
      }

      List<String> result = new ArrayList<>();
      Map<String, Path> backups = Staging.latestBackups(this.backupDir());

      for (InstalledMod mod : this.enumerator.enumerate()) {
         if (mod.jarPath() != null && backups.containsKey(mod.modId())) {
            result.add(mod.modId());
         }
      }

      return result;
   }

   private List<InstalledMod> computeHashes(List<InstalledMod> mods) {
      List<InstalledMod> result = new ArrayList<>();

      for (InstalledMod mod : mods) {
         if (mod.jarPath() != null) {
            String sha512 = null;

            try {
               sha512 = HashUtil.sha512(mod.jarPath());
            } catch (Exception e) {
               UpdateBeacon.LOGGER.debug("Could not SHA-512 hash {}: {}", mod.modId(), e.getMessage());
            }

            if (sha512 != null) {
               result.add(new InstalledMod(mod.modId(), mod.displayName(), mod.version(), mod.jarPath(), sha512));
            }
         }
      }

      return result;
   }

   private static boolean channelAccepted(String versionType, String policy) {
      return versionType == null ? true : channelRank(versionType) >= channelRank(policy);
   }

   private static int channelRank(String type) {
      if (type == null) {
         return 0;
      }

      return switch (type.toLowerCase()) {
         case "release" -> 2;
         case "beta" -> 1;
         default -> 0;
      };
   }

   private Path stageDir() {
      return this.serverDir.resolve(".updatebeacon").resolve("staged");
   }

   private Path backupDir() {
      return this.serverDir.resolve(".updatebeacon").resolve("backup");
   }

   public List<UpdateInfo> getLastResult() {
      return this.lastResult;
   }

   public List<StagedUpdate> getLastStagedUpdates() {
      return this.lastStagedUpdates;
   }

   public List<InstalledMod> getLastEnumerated() {
      return this.lastEnumerated;
   }

   public UpdateBeaconConfig getConfig() {
      return this.config;
   }

   public boolean hasPendingApply() {
      return this.pendingApply;
   }

   public Path getServerDir() {
      return this.serverDir;
   }

   public void shutdown() {
      this.executor.shutdown();
   }
}
