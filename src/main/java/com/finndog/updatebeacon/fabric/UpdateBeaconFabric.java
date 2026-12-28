package com.finndog.updatebeacon.fabric;

import com.finndog.updatebeacon.UpdateBeacon;
import com.finndog.updatebeacon.UpdateBeaconComponents;
import com.finndog.updatebeacon.command.UpdateBeaconCommand;
import com.finndog.updatebeacon.config.UpdateBeaconConfig;
import com.finndog.updatebeacon.core.UpdateChecker;
import com.finndog.updatebeacon.downloads.StagedUpdate;
import com.finndog.updatebeacon.notifications.ChatNotifier;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.permissions.Permission.HasCommandLevel;
import net.minecraft.server.players.NameAndId;

public class UpdateBeaconFabric implements ModInitializer {
   private static final boolean CI_MODE = System.getProperty("updatebeacon.ci") != null;
   private static volatile int ciExitCode = 0;
   private UpdateBeaconConfig config;
   private volatile UpdateChecker checker;
   private MinecraftServer server;
   private final AtomicInteger tickCounter = new AtomicInteger(0);
   private final AtomicReference<List<StagedUpdate>> staged = new AtomicReference<>(List.of());

   @Override
   public void onInitialize() {
      UpdateBeacon.VERSION = FabricLoader.getInstance()
         .getModContainer("updatebeacon")
         .map(c -> c.getMetadata().getVersion().getFriendlyString())
         .orElse("unknown");
      ServerLifecycleEvents.SERVER_STARTING.register(srv -> {
         this.server = srv;
         this.config = UpdateBeaconConfig.load(FabricLoader.getInstance().getConfigDir());
         if (this.config.enabled()) {
            this.initChecker();
         }
      });
      ServerLifecycleEvents.SERVER_STARTED.register(srv -> {
         if (this.config != null && this.config.enabled()) {
            if (CI_MODE) {
               Runtime.getRuntime().addShutdownHook(new Thread(() -> Runtime.getRuntime().halt(ciExitCode)));
               this.checker.runAsync(updates -> {
                  ciExitCode = updates.isEmpty() ? 0 : 1;
                  UpdateBeacon.LOGGER.info("UpdateBeacon CI: {} update(s) found. Exit code: {}", updates.size(), ciExitCode);
                  srv.execute(() -> srv.halt(false));
               }, () -> {
                  ciExitCode = 2;
                  UpdateBeacon.LOGGER.error("UpdateBeacon CI: update check failed. Exit code: {}", ciExitCode);
                  srv.execute(() -> srv.halt(false));
               });
            } else if (this.config.checkOnStartup()) {
               this.checker.runAsync();
            }
         }
      });
      ServerLifecycleEvents.SERVER_STOPPING.register(srv -> {
         if (this.checker != null && (this.checker.hasPendingApply() || this.config.autoApply())) {
            this.checker.applyStaged();
         }

         if (this.checker != null) {
            this.checker.shutdown();
         }
      });
      CommandRegistrationCallback.EVENT
         .register((dispatcher, registryAccess, environment) -> UpdateBeaconCommand.register(dispatcher, () -> this.checker, this::reload));
      ServerTickEvents.END_SERVER_TICK.register(srv -> {
         if (this.config != null && this.config.enabled() && this.checker != null && this.config.checkIntervalMinutes() > 0) {
            int ticks = this.config.checkIntervalMinutes() * 60 * 20;
            if (this.tickCounter.incrementAndGet() >= ticks) {
               this.tickCounter.set(0);
               this.checker.runAsync();
            }
         }
      });
      ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
         if (this.config != null && this.config.enabled() && this.config.chatEnabled()) {
            if (this.checker != null && !this.checker.getLastResult().isEmpty()) {
               if (!this.config.chatOpsOnly() || srv.getPlayerList().isOp(new NameAndId(handler.player.getGameProfile()))) {
                  if (handler.player.permissions().hasPermission(new HasCommandLevel(PermissionLevel.byId(this.config.chatPermissionLevel())))) {
                     for (Component line : UpdateBeaconComponents.updateSummary(this.checker.getLastResult())) {
                        handler.player.sendSystemMessage(line);
                     }
                  }
               }
            }
         }
      });
      UpdateBeacon.LOGGER.info("UpdateBeacon loaded (Fabric).");
   }

   private void initChecker() {
      this.checker = new UpdateChecker(
         new FabricModEnumerator(),
         this.config,
         SharedConstants.getCurrentVersion().name(),
         () -> new ChatNotifier(this.config, this.server),
         FabricLoader.getInstance().getGameDir(),
         FabricLoader.getInstance().getConfigDir(),
         this.staged
      );
   }

   private void reload() {
      if (this.checker != null) {
         this.checker.shutdown();
      }

      this.config = UpdateBeaconConfig.load(FabricLoader.getInstance().getConfigDir());
      this.tickCounter.set(0);
      if (this.config.enabled() && this.server != null) {
         this.initChecker();
      } else {
         this.checker = null;
      }
   }
}
