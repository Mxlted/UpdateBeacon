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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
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
   /** Shared with the checker that takes over after a reload, so that a reload does not forget what is staged. */
   private final AtomicReference<List<StagedUpdate>> staged;
   private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
      Thread t = new Thread(r, "updatebeacon-checker");
      t.setDaemon(true);
      return t;
   });
   private volatile List<UpdateInfo> lastResult = List.of();
   private volatile List<InstalledMod> lastEnumerated = List.of();
   private volatile CheckState lastCheck = CheckState.NONE_YET;

   public UpdateChecker(
      ModEnumerator enumerator,
      UpdateBeaconConfig config,
      String gameVersion,
      Supplier<ChatNotifier> chatNotifierFactory,
      Path serverDir,
      Path configDir,
      AtomicReference<List<StagedUpdate>> staged
   ) {
      this.enumerator = enumerator;
      this.config = config;
      this.gameVersion = gameVersion;
      this.serverDir = serverDir;
      this.configDir = configDir;
      this.staged = staged;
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

   public void runAsync(Consumer<List<UpdateInfo>> onSuccess, Runnable onFailure) {
      this.submit("Update check failed", () -> {
         this.run(false);
         return this.lastResult;
      }, onSuccess, onFailure);
   }

   /** Passes on what has been downloaded now. More can be staged. */
   public void downloadAsync(Consumer<List<StagedUpdate>> onSuccess, Runnable onFailure) {
      this.submit("Download failed", () -> {
         if (this.lastResult.isEmpty()) {
            this.run(false);
         }

         return this.download(this.lastResult);
      }, onSuccess, onFailure);
   }

   /** Asks Modrinth which version each installed jar is. Jars that it does not know are left out. */
   public void scanAsync(Consumer<Map<String, ModrinthClient.VersionData>> onSuccess, Runnable onFailure) {
      this.submit(
         "Scan failed", () -> new ModrinthClient(this.enumerator.loaderName(), this.gameVersion).lookupFiles(this.lastEnumerated), onSuccess, onFailure
      );
   }

   /** Runs the task on the checker's thread, then calls one of the two there. */
   private <T> void submit(String errorMessage, Callable<T> task, Consumer<T> onSuccess, Runnable onFailure) {
      this.executor.submit(() -> {
         T result;

         try {
            result = task.call();
         } catch (Throwable t) {
            UpdateBeacon.LOGGER.error(errorMessage, t);
            onFailure.run();
            return;
         }

         onSuccess.accept(result);
      });
   }

   private void run(boolean fireNotifiers) throws Exception {
      try {
         this.check(fireNotifiers);
      } catch (Throwable t) {
         this.lastCheck = CheckState.FAILED;
         throw t;
      }
   }

   private void check(boolean fireNotifiers) throws Exception {
      List<InstalledMod> installed = this.enumerator.enumerate();
      List<InstalledMod> hashed = this.computeHashes(installed);
      this.lastEnumerated = hashed;
      if (hashed.isEmpty()) {
         UpdateBeacon.LOGGER.info("No hashable mods found to check.");
         this.lastCheck = CheckState.WORKED;
      } else {
         List<InstalledMod> filtered = hashed.stream()
            .filter(m -> !this.config.ignoredModIds().contains(m.modId()))
            .filter(m -> !this.config.modPins().containsKey(m.modId()))
            .toList();
         ModrinthClient modrinth = new ModrinthClient(this.enumerator.loaderName(), this.gameVersion);
         Map<String, ModrinthClient.VersionData> mrLatest = modrinth.checkUpdates(hashed);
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
         this.lastCheck = CheckState.WORKED;
         if (this.serverDir != null && this.config.autoDownload()) {
            this.download(updates);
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

   /** Downloads and stages the updates. Returns those that worked. */
   private List<StagedUpdate> download(List<UpdateInfo> updates) {
      List<UpdateInfo> wanted = updates.stream().filter(u -> this.mayUpdate(u.modId())).toList();
      if (wanted.isEmpty()) {
         return List.of();
      }

      List<StagedUpdate> downloaded = this.downloader.download(wanted, this.stageDir(), this.config.downloadAllowedModIds());

      for (StagedUpdate s : downloaded) {
         HistoryLog.record(
            this.serverDir,
            "DOWNLOADED",
            s.modId(),
            s.currentVersion(),
            s.latestVersion(),
            wanted.stream().filter(u -> u.modId().equals(s.modId())).findFirst().map(UpdateInfo::source).orElse(UpdateSource.MODRINTH)
         );
      }

      this.stage(downloaded);
      return downloaded;
   }

   /** Adds to what is staged. Whatever was staged for the same mods before is replaced, the rest stays. */
   private void stage(List<StagedUpdate> added) {
      this.staged.updateAndGet(current -> {
         List<StagedUpdate> result = new ArrayList<>(current);
         result.removeIf(s -> added.stream().anyMatch(a -> a.modId().equals(s.modId())));
         result.addAll(added);
         return List.copyOf(result);
      });
   }

   /** Whether the config lets this mod be updated. That can change after the check or the download. */
   private boolean mayUpdate(String modId) {
      List<String> allowed = this.config.downloadAllowedModIds();
      return !this.config.ignoredModIds().contains(modId)
         && !this.config.modPins().containsKey(modId)
         && (allowed.isEmpty() || allowed.contains(modId));
   }

   public void applyStaged() {
      List<StagedUpdate> pending = this.getLastStagedUpdates();
      if (this.serverDir != null && !pending.isEmpty()) {
         if (WINDOWS) {
            try {
               this.applyAfterExit(null);
               UpdateBeacon.LOGGER.info("{} staged update(s) will be installed once the server has stopped.", pending.size());
            } catch (IOException e) {
               UpdateBeacon.LOGGER.warn("Could not start the script that installs staged updates: {}", e.getMessage());
            }

            return;
         }

         List<StagedUpdate> applied = Staging.apply(pending, this.backupDir(), this.config.downloadBackup());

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
         this.staged.set(List.of());
      }
   }

   /** Windows only: hands the staged jars to a script that installs them after the server process has ended. */
   public void applyAfterExit(Path startScript) throws IOException {
      Path dir = this.serverDir.toAbsolutePath().normalize();
      WindowsApplyScript.start(dir, this.getLastStagedUpdates(), this.backupDir(), this.config.downloadBackup(), startScript);
      this.staged.set(List.of());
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

         this.stage(List.of(new StagedUpdate(modId, mod.displayName(), mod.version(), StagedUpdate.PREVIOUS, stagedJar, mod.jarPath())));
         HistoryLog.record(this.serverDir, "ROLLBACK_STAGED", modId, mod.version(), StagedUpdate.PREVIOUS, null);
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

   public CheckState getLastCheck() {
      return this.lastCheck;
   }

   /** What the next server stop installs: rollbacks, and the updates that the config still allows. */
   public List<StagedUpdate> getLastStagedUpdates() {
      return this.staged.get().stream().filter(s -> s.isRollback() || this.mayUpdate(s.modId())).toList();
   }

   public List<InstalledMod> getLastEnumerated() {
      return this.lastEnumerated;
   }

   public UpdateBeaconConfig getConfig() {
      return this.config;
   }

   public boolean hasPendingApply() {
      return !this.getLastStagedUpdates().isEmpty();
   }

   public Path getServerDir() {
      return this.serverDir;
   }

   public void shutdown() {
      this.executor.shutdown();
   }

   /** How the newest update check went. While it is NONE_YET or FAILED, it is not known whether the mods are up to date. */
   public enum CheckState {
      NONE_YET,
      WORKED,
      FAILED
   }
}
