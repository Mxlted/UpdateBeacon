package com.finndog.updatebeacon;

import com.finndog.updatebeacon.core.InstalledMod;
import com.finndog.updatebeacon.core.UpdateInfo;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.ClickEvent.OpenUrl;

public final class UpdateBeaconComponents {
   private UpdateBeaconComponents() {
   }

   public static MutableComponent prefix() {
      return Component.literal("[UpdateBeacon]").withStyle(ChatFormatting.GOLD);
   }

   public static MutableComponent updateRow(UpdateInfo u) {
      MutableComponent row = Component.empty()
         .append(Component.literal("  ▸ ").withStyle(ChatFormatting.DARK_AQUA))
         .append(Component.literal("[MR] ").withStyle(ChatFormatting.GREEN))
         .append(Component.literal(u.displayName()).withStyle(ChatFormatting.WHITE))
         .append(Component.literal("  " + u.currentVersion()).withStyle(ChatFormatting.GRAY))
         .append(Component.literal(" -> ").withStyle(ChatFormatting.DARK_GRAY))
         .append(Component.literal(u.latestVersion() + "  ").withStyle(ChatFormatting.GREEN))
         .append(
            Component.literal("[^]")
               .withStyle(s -> s.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(new OpenUrl(URI.create(u.projectUrl()))))
         );
      if (!u.unsatisfiedDeps().isEmpty()) {
         row = row.append(Component.literal("  [!]").withStyle(ChatFormatting.RED));
      }

      return row;
   }

   public static MutableComponent pinnedRow(InstalledMod mod, String pinnedVersion) {
      return Component.empty()
         .append(Component.literal("  ▸ ").withStyle(ChatFormatting.DARK_AQUA))
         .append(Component.literal("[PIN] ").withStyle(ChatFormatting.AQUA))
         .append(Component.literal(mod.displayName()).withStyle(ChatFormatting.WHITE))
         .append(Component.literal("  pinned at ").withStyle(ChatFormatting.DARK_GRAY))
         .append(Component.literal(pinnedVersion).withStyle(ChatFormatting.GRAY));
   }

   public static List<Component> updateSummary(List<UpdateInfo> updates) {
      return updateSummary(null, updates, List.of(), Map.of());
   }

   /** @param problem why the updates may be incomplete, which takes the place of "up to date"; or null */
   public static List<Component> updateSummary(Component problem, List<UpdateInfo> updates, List<InstalledMod> installed, Map<String, String> pins) {
      List<Component> lines = new ArrayList<>();
      if (problem != null) {
         lines.add(problem);
      } else if (updates.isEmpty()) {
         lines.add(prefix().append(Component.literal(" All mods are up to date.").withStyle(ChatFormatting.GREEN)));
      }

      if (!updates.isEmpty()) {
         int n = updates.size();
         lines.add(prefix().append(Component.literal(" " + n + " update" + (n == 1 ? "" : "s") + " available:").withStyle(ChatFormatting.YELLOW)));

         for (UpdateInfo u : updates) {
            lines.add(updateRow(u));
         }
      }

      if (!pins.isEmpty() && !installed.isEmpty()) {
         lines.add(prefix().append(Component.literal(" " + pins.size() + " mod" + (pins.size() == 1 ? "" : "s") + " pinned:").withStyle(ChatFormatting.AQUA)));

         for (InstalledMod mod : installed) {
            String pv = pins.get(mod.modId());
            if (pv != null) {
               lines.add(pinnedRow(mod, pv));
            }
         }
      }

      return lines;
   }

   public static List<Component> depWarnings(UpdateInfo u) {
      if (u.unsatisfiedDeps().isEmpty()) {
         return List.of();
      }

      List<Component> lines = new ArrayList<>();
      lines.add(
         Component.empty()
            .append(Component.literal("  [!] Missing deps: ").withStyle(ChatFormatting.RED))
            .append(Component.literal(String.join(", ", u.unsatisfiedDeps())).withStyle(ChatFormatting.YELLOW))
      );
      return lines;
   }

   public static List<Component> changelogLines(String changelog) {
      if (changelog != null && !changelog.isBlank()) {
         List<Component> lines = new ArrayList<>();
         lines.add(Component.literal("  Changelog:").withStyle(ChatFormatting.DARK_GRAY));
         int shown = 0;

         for (String raw : changelog.split("\n")) {
            String line = raw.strip();
            if (!line.isEmpty() && !line.startsWith("##") && !line.startsWith("===") && (!line.startsWith("<") || !line.contains(">"))) {
               String display = line.length() > 80 ? line.substring(0, 77) + "..." : line;
               lines.add(Component.literal("    " + display).withStyle(ChatFormatting.GRAY));
               if (++shown >= 5) {
                  lines.add(Component.literal("    ...").withStyle(ChatFormatting.DARK_GRAY));
                  break;
               }
            }
         }

         return lines;
      } else {
         return List.of();
      }
   }
}
