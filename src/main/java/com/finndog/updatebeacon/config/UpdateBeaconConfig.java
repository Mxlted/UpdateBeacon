package com.finndog.updatebeacon.config;

import com.finndog.updatebeacon.UpdateBeacon;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;

public class UpdateBeaconConfig {
   private boolean enabled = true;
   private boolean checkOnStartup = true;
   private int checkIntervalMinutes = 0;
   private List<String> ignoredModIds = new ArrayList<>();
   private boolean quietWhenNoUpdates = true;
   private boolean consoleEnabled = true;
   private boolean chatEnabled = true;
   private boolean chatOpsOnly = true;
   private int chatPermissionLevel = 2;
   private List<UpdateBeaconConfig.WebhookTarget> webhooks = new ArrayList<>();
   private boolean autoDownload = false;
   private boolean autoApply = false;
   private boolean downloadBackup = true;
   private List<String> downloadAllowedModIds = new ArrayList<>();
   private int applyCountdownSeconds = 300;
   private Map<String, String> modChannels = new LinkedHashMap<>();
   private Map<String, String> modPins = new LinkedHashMap<>();

   public static UpdateBeaconConfig load(Path configDir) {
      Path file = configDir.resolve("updatebeacon.toml");
      UpdateBeaconConfig cfg = new UpdateBeaconConfig();
      if (!Files.exists(file)) {
         cfg.writeDefault(file);
         return cfg;
      }

      try {
         String content = Files.readString(file);
         cfg.parse(content);
      } catch (IOException e) {
         UpdateBeacon.LOGGER.warn("Could not read updatebeacon.toml, using defaults: {}", e.getMessage());
      }

      return cfg;
   }

   private void parse(String toml) {
      String section = "";
      boolean inWebhookArray = false;
      String wUrl = null;
      String wFormat = "discord_embed";

      for (String raw : toml.split("\n")) {
         String line = raw.strip();
         if (!line.isEmpty() && !line.startsWith("#")) {
            if (line.startsWith("[[")) {
               if (inWebhookArray && wUrl != null && !wUrl.isBlank()) {
                  this.webhooks.add(new UpdateBeaconConfig.WebhookTarget(wUrl, wFormat));
               }

               String arrSection = line.substring(2, line.indexOf("]]")).trim();
               inWebhookArray = arrSection.equals("webhooks");
               wUrl = null;
               wFormat = "discord_embed";
               section = arrSection;
            } else if (line.startsWith("[")) {
               if (inWebhookArray && wUrl != null && !wUrl.isBlank()) {
                  this.webhooks.add(new UpdateBeaconConfig.WebhookTarget(wUrl, wFormat));
                  wUrl = null;
               }

               inWebhookArray = false;
               section = line.substring(1, line.indexOf(93)).trim();
            } else {
               int eq = line.indexOf(61);
               if (eq >= 0) {
                  String key = line.substring(0, eq).strip();
                  String val = line.substring(eq + 1).strip();
                  if (inWebhookArray) {
                     switch (key) {
                        case "url":
                           wUrl = this.stripQuotes(val);
                           break;
                        case "format":
                           wFormat = this.stripQuotes(val);
                     }
                  } else if (section.equals("mod_policy")) {
                     this.modChannels.put(key, this.stripQuotes(val));
                  } else if (section.equals("mod_pins")) {
                     this.modPins.put(key, this.stripQuotes(val));
                  } else {
                     switch (section + "." + key) {
                        case "general.enabled":
                           this.enabled = this.parseBool(val);
                           break;
                        case "general.check_on_startup":
                           this.checkOnStartup = this.parseBool(val);
                           break;
                        case "general.check_interval_minutes":
                           this.checkIntervalMinutes = this.parseInt(val, 0);
                           break;
                        case "ignore.quiet_when_no_updates":
                           this.quietWhenNoUpdates = this.parseBool(val);
                           break;
                        case "ignore.mod_ids":
                           this.ignoredModIds = this.parseStringList(val);
                           break;
                        case "console.enabled":
                           this.consoleEnabled = this.parseBool(val);
                           break;
                        case "chat.enabled":
                           this.chatEnabled = this.parseBool(val);
                           break;
                        case "chat.ops_only":
                           this.chatOpsOnly = this.parseBool(val);
                           break;
                        case "chat.permission_level":
                           this.chatPermissionLevel = this.parseInt(val, 2);
                           break;
                        case "downloads.auto_download":
                           this.autoDownload = this.parseBool(val);
                           break;
                        case "downloads.auto_apply":
                           this.autoApply = this.parseBool(val);
                           break;
                        case "downloads.backup":
                           this.downloadBackup = this.parseBool(val);
                           break;
                        case "downloads.allowed_mod_ids":
                           this.downloadAllowedModIds = this.parseStringList(val);
                           break;
                        case "downloads.apply_countdown_seconds":
                           this.applyCountdownSeconds = this.parseInt(val, 300);
                     }
                  }
               }
            }
         }
      }

      if (inWebhookArray && wUrl != null && !wUrl.isBlank()) {
         this.webhooks.add(new UpdateBeaconConfig.WebhookTarget(wUrl, wFormat));
      }
   }

   private void writeDefault(Path file) {
      String content = "[general]\nenabled = true\ncheck_on_startup = true\ncheck_interval_minutes = 0\n\n[ignore]\nmod_ids = []\nquiet_when_no_updates = true\n\n[console]\nenabled = true\n\n[chat]\nenabled = true\nops_only = true\npermission_level = 2\n\n# Add one [[webhooks]] block per target. Supported formats: discord_embed, generic_json\n# [[webhooks]]\n# url = \"\"\n# format = \"discord_embed\"\n\n[downloads]\nauto_download = false\nauto_apply = false\nbackup = true\nallowed_mod_ids = []\napply_countdown_seconds = 300\n\n# Per-mod update channel: \"release\", \"beta\", or \"alpha\"\n[mod_policy]\n# lithium = \"beta\"\n\n# Pin a mod to prevent update notifications. Use /updatebeacon pin <modid>\n[mod_pins]\n";

      try {
         Files.createDirectories(file.getParent());
         Files.writeString(file, content);
      } catch (IOException e) {
         UpdateBeacon.LOGGER.warn("Could not write default updatebeacon.toml: {}", e.getMessage());
      }
   }

   public void addIgnoredMod(String modId) {
      if (!this.ignoredModIds.contains(modId)) {
         this.ignoredModIds = new ArrayList<>(this.ignoredModIds);
         this.ignoredModIds.add(modId);
      }
   }

   public void removeIgnoredMod(String modId) {
      this.ignoredModIds = new ArrayList<>(this.ignoredModIds);
      this.ignoredModIds.remove(modId);
   }

   public void saveIgnoreList(Path configDir) {
      Path file = configDir.resolve("updatebeacon.toml");

      try {
         if (!Files.exists(file)) {
            this.writeDefault(file);
            return;
         }

         String content = Files.readString(file);
         String newValue = "[" + this.ignoredModIds.stream().map(v -> "\"" + v + "\"").collect(Collectors.joining(", ")) + "]";
         content = this.replaceKeyLine(content, "mod_ids", "mod_ids = " + newValue);
         Files.writeString(file, content);
      } catch (IOException e) {
         UpdateBeacon.LOGGER.warn("Could not persist ignore list: {}", e.getMessage());
      }
   }

   public void pinMod(String modId, String version) {
      this.modPins = new LinkedHashMap<>(this.modPins);
      this.modPins.put(modId, version);
   }

   public void unpinMod(String modId) {
      this.modPins = new LinkedHashMap<>(this.modPins);
      this.modPins.remove(modId);
   }

   public void savePins(Path configDir) {
      this.saveMapSection(configDir, "mod_pins", this.modPins);
   }

   public void setModChannel(String modId, String channel) {
      this.modChannels = new LinkedHashMap<>(this.modChannels);
      this.modChannels.put(modId, channel);
   }

   public void clearModChannel(String modId) {
      this.modChannels = new LinkedHashMap<>(this.modChannels);
      this.modChannels.remove(modId);
   }

   public void saveModChannels(Path configDir) {
      this.saveMapSection(configDir, "mod_policy", this.modChannels);
   }

   private void saveMapSection(Path configDir, String sectionName, Map<String, String> entries) {
      Path file = configDir.resolve("updatebeacon.toml");

      try {
         if (!Files.exists(file)) {
            this.writeDefault(file);
         }

         String content = Files.readString(file);
         content = this.replaceOrAddMapSection(content, sectionName, entries);
         Files.writeString(file, content);
      } catch (IOException e) {
         UpdateBeacon.LOGGER.warn("Could not persist [{}]: {}", sectionName, e.getMessage());
      }
   }

   private String replaceOrAddMapSection(String content, String sectionName, Map<String, String> entries) {
      String header = "[" + sectionName + "]";
      StringBuilder newBlock = new StringBuilder(header).append("\n");

      for (Entry<String, String> e : entries.entrySet()) {
         newBlock.append(e.getKey()).append(" = \"").append(e.getValue()).append("\"\n");
      }

      String[] lines = content.split("\n", -1);
      int secLine = -1;
      int nextSecLine = lines.length;

      for (int i = 0; i < lines.length; i++) {
         String s = lines[i].strip();
         if (s.equals(header)) {
            secLine = i;
         } else if (secLine >= 0 && s.startsWith("[") && !s.startsWith("[[")) {
            nextSecLine = i;
            break;
         }
      }

      if (secLine < 0) {
         return content + (content.endsWith("\n") ? "\n" : "\n\n") + newBlock;
      }

      StringBuilder result = new StringBuilder();

      for (int i = 0; i < secLine; i++) {
         result.append(lines[i]).append('\n');
      }

      result.append(newBlock);
      if (nextSecLine < lines.length) {
         result.append('\n');

         for (int i = nextSecLine; i < lines.length; i++) {
            result.append(lines[i]);
            if (i < lines.length - 1) {
               result.append('\n');
            }
         }
      }

      return result.toString();
   }

   private String replaceKeyLine(String content, String key, String replacement) {
      String[] lines = content.split("\n", -1);

      for (int i = 0; i < lines.length; i++) {
         String stripped = lines[i].strip();
         if (!stripped.startsWith("#")) {
            int eq = stripped.indexOf(61);
            if (eq >= 0 && stripped.substring(0, eq).strip().equals(key)) {
               lines[i] = replacement;
               break;
            }
         }
      }

      return String.join("\n", lines);
   }

   private boolean parseBool(String val) {
      return "true".equalsIgnoreCase(val.strip());
   }

   private int parseInt(String val, int def) {
      try {
         return Integer.parseInt(val.strip());
      } catch (NumberFormatException e) {
         return def;
      }
   }

   private String stripQuotes(String val) {
      String v = val.strip();
      return v.startsWith("\"") && v.endsWith("\"") ? v.substring(1, v.length() - 1) : v;
   }

   private List<String> parseStringList(String val) {
      List<String> list = new ArrayList<>();
      String v = val.strip();
      if (!v.startsWith("[")) {
         return list;
      }

      v = v.substring(1, v.lastIndexOf(93));

      for (String part : v.split(",")) {
         String s = this.stripQuotes(part.strip());
         if (!s.isEmpty()) {
            list.add(s);
         }
      }

      return list;
   }

   public boolean enabled() {
      return this.enabled;
   }

   public boolean checkOnStartup() {
      return this.checkOnStartup;
   }

   public int checkIntervalMinutes() {
      return this.checkIntervalMinutes;
   }

   public List<String> ignoredModIds() {
      return this.ignoredModIds;
   }

   public boolean quietWhenNoUpdates() {
      return this.quietWhenNoUpdates;
   }

   public boolean consoleEnabled() {
      return this.consoleEnabled;
   }

   public boolean chatEnabled() {
      return this.chatEnabled;
   }

   public boolean chatOpsOnly() {
      return this.chatOpsOnly;
   }

   public int chatPermissionLevel() {
      return this.chatPermissionLevel;
   }

   public List<UpdateBeaconConfig.WebhookTarget> webhooks() {
      return this.webhooks;
   }

   public boolean autoDownload() {
      return this.autoDownload;
   }

   public boolean autoApply() {
      return this.autoApply;
   }

   public boolean downloadBackup() {
      return this.downloadBackup;
   }

   public List<String> downloadAllowedModIds() {
      return this.downloadAllowedModIds;
   }

   public int applyCountdownSeconds() {
      return this.applyCountdownSeconds;
   }

   public Map<String, String> modChannels() {
      return this.modChannels;
   }

   public Map<String, String> modPins() {
      return this.modPins;
   }

   public record WebhookTarget(String url, String format) {
   }
}
