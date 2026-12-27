package com.finndog.updatebeacon.notifications;

import com.finndog.updatebeacon.UpdateBeaconComponents;
import com.finndog.updatebeacon.config.UpdateBeaconConfig;
import com.finndog.updatebeacon.core.UpdateInfo;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.permissions.Permission.HasCommandLevel;
import net.minecraft.server.players.NameAndId;

public class ChatNotifier implements Notifier {
   private final UpdateBeaconConfig config;
   private final MinecraftServer server;

   public ChatNotifier(UpdateBeaconConfig config, MinecraftServer server) {
      this.config = config;
      this.server = server;
   }

   @Override
   public void notify(List<UpdateInfo> updates) {
      List<ServerPlayer> targets = this.server
         .getPlayerList()
         .getPlayers()
         .stream()
         .filter(p -> !this.config.chatOpsOnly() || this.server.getPlayerList().isOp(new NameAndId(p.getGameProfile())))
         .filter(p -> p.permissions().hasPermission(new HasCommandLevel(PermissionLevel.byId(this.config.chatPermissionLevel()))))
         .toList();
      if (!targets.isEmpty()) {
         for (Component line : UpdateBeaconComponents.updateSummary(updates)) {
            for (ServerPlayer player : targets) {
               player.sendSystemMessage(line);
            }
         }
      }
   }

   @Override
   public boolean enabled() {
      return this.config.chatEnabled();
   }
}
