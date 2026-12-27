package com.finndog.updatebeacon.notifications;

import com.finndog.updatebeacon.UpdateBeacon;
import com.finndog.updatebeacon.config.UpdateBeaconConfig;
import com.finndog.updatebeacon.core.UpdateInfo;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;

public class WebhookNotifier implements Notifier {
   private final UpdateBeaconConfig config;
   private final HttpClient http;

   public WebhookNotifier(UpdateBeaconConfig config) {
      this.config = config;
      this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10L)).build();
   }

   @Override
   public void notify(List<UpdateInfo> updates) {
      if (!updates.isEmpty()) {
         for (UpdateBeaconConfig.WebhookTarget target : this.config.webhooks()) {
            this.send(target, updates);
         }
      }
   }

   private void send(UpdateBeaconConfig.WebhookTarget target, List<UpdateInfo> updates) {
      String body = switch (target.format()) {
         case "generic_json" -> this.buildGenericJson(updates);
         default -> this.buildDiscordEmbed(updates);
      };

      try {
         HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(target.url()))
            .header("Content-Type", "application/json")
            .header("User-Agent", "UpdateBeacon/" + UpdateBeacon.VERSION)
            .POST(BodyPublishers.ofString(body))
            .timeout(Duration.ofSeconds(15L))
            .build();
         HttpResponse<String> response = this.http.send(request, BodyHandlers.ofString());
         if (response.statusCode() < 200 || response.statusCode() >= 300) {
            UpdateBeacon.LOGGER.warn("Webhook [{}] returned {}: {}", target.format(), response.statusCode(), response.body());
         }
      } catch (Exception e) {
         UpdateBeacon.LOGGER.warn("Webhook [{}] delivery failed: {}", target.format(), e.getMessage());
      }
   }

   private String buildDiscordEmbed(List<UpdateInfo> updates) {
      StringBuilder fields = new StringBuilder();

      for (int i = 0; i < updates.size(); i++) {
         UpdateInfo u = updates.get(i);
         if (i > 0) {
            fields.append(',');
         }

         String value = u.currentVersion() + " -> " + u.latestVersion() + "\n[Modrinth](" + u.projectUrl() + ")";
         String snippet = this.buildChangelogSnippet(u.changelog());
         if (!snippet.isEmpty()) {
            value = value + "\n\n" + snippet;
         }

         if (!u.unsatisfiedDeps().isEmpty()) {
            value = value + "\n**Warning:** missing deps: " + String.join(", ", u.unsatisfiedDeps());
         }

         if (value.length() > 1024) {
            value = value.substring(0, 1021) + "...";
         }

         fields.append("{\"name\":\"")
            .append(this.escape(u.displayName()))
            .append("\",")
            .append("\"value\":\"")
            .append(this.escape(value))
            .append("\",\"inline\":false}");
      }

      String footer = "UpdateBeacon v" + UpdateBeacon.VERSION;
      if (this.config.checkIntervalMinutes() > 0) {
         footer = footer + " | next check in " + this.config.checkIntervalMinutes() + "m";
      }

      return "{\"embeds\":[{\"title\":\"UpdateBeacon: "
         + updates.size()
         + " update"
         + (updates.size() == 1 ? "" : "s")
         + " available\",\"color\":16776960,\"fields\":["
         + fields
         + "],\"footer\":{\"text\":\""
         + this.escape(footer)
         + "\"}}]}";
   }

   private String buildChangelogSnippet(String changelog) {
      if (changelog != null && !changelog.isBlank()) {
         StringBuilder sb = new StringBuilder();
         int count = 0;

         for (String raw : changelog.split("\n")) {
            String line = raw.strip();
            if (!line.isEmpty() && !line.startsWith("##") && !line.startsWith("===") && (!line.startsWith("<") || !line.contains(">"))) {
               if (line.length() > 80) {
                  line = line.substring(0, 77) + "...";
               }

               if (sb.length() > 0) {
                  sb.append('\n');
               }

               sb.append(line);
               if (++count >= 3) {
                  break;
               }
            }
         }

         return sb.toString();
      } else {
         return "";
      }
   }

   private String buildGenericJson(List<UpdateInfo> updates) {
      StringBuilder arr = new StringBuilder();

      for (int i = 0; i < updates.size(); i++) {
         UpdateInfo u = updates.get(i);
         if (i > 0) {
            arr.append(',');
         }

         arr.append("{\"modId\":\"")
            .append(this.escape(u.modId()))
            .append("\",")
            .append("\"current\":\"")
            .append(this.escape(u.currentVersion()))
            .append("\",")
            .append("\"latest\":\"")
            .append(this.escape(u.latestVersion()))
            .append("\",")
            .append("\"url\":\"")
            .append(this.escape(u.projectUrl()))
            .append("\",")
            .append("\"source\":\"")
            .append(this.escape(u.source().name().toLowerCase()))
            .append("\",")
            .append("\"downloadAvailable\":")
            .append(u.downloadAvailable())
            .append('}');
      }

      return "{\"updates\":[" + arr + "]}";
   }

   private String escape(String s) {
      return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
   }

   @Override
   public boolean enabled() {
      return !this.config.webhooks().isEmpty();
   }
}
