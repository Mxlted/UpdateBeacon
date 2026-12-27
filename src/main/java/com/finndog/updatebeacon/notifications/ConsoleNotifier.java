package com.finndog.updatebeacon.notifications;

import com.finndog.updatebeacon.UpdateBeacon;
import com.finndog.updatebeacon.config.UpdateBeaconConfig;
import com.finndog.updatebeacon.core.UpdateInfo;
import java.util.List;

public class ConsoleNotifier implements Notifier {
   private final UpdateBeaconConfig config;

   public ConsoleNotifier(UpdateBeaconConfig config) {
      this.config = config;
   }

   @Override
   public void notify(List<UpdateInfo> updates) {
      if (updates.isEmpty()) {
         UpdateBeacon.LOGGER.info("All mods are up to date.");
      } else {
         UpdateBeacon.LOGGER.info("UpdateBeacon found {} mod update{} available:", updates.size(), updates.size() == 1 ? "" : "s");

         for (UpdateInfo u : updates) {
            if (u.downloadAvailable()) {
               UpdateBeacon.LOGGER.info("  - {}: {} -> {} ({})", u.displayName(), u.currentVersion(), u.latestVersion(), u.projectUrl());
            } else {
               UpdateBeacon.LOGGER
                  .info("  - {}: {} -> {} (download unavailable, manual update: {})", u.displayName(), u.currentVersion(), u.latestVersion(), u.projectUrl());
            }
         }
      }
   }

   @Override
   public boolean enabled() {
      return this.config.consoleEnabled();
   }
}
