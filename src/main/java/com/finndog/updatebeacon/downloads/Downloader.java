package com.finndog.updatebeacon.downloads;

import com.finndog.updatebeacon.UpdateBeacon;
import com.finndog.updatebeacon.core.UpdateInfo;
import com.finndog.updatebeacon.util.HashUtil;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public class Downloader {
   /** The name comes from the download URL and is used in paths and in the restart script, so it may only hold harmless characters. */
   private static final Pattern SAFE_JAR_NAME = Pattern.compile("[\\w .+()\\[\\]-]+\\.jar", Pattern.CASE_INSENSITIVE);
   private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10L)).build();

   public List<StagedUpdate> download(List<UpdateInfo> updates, Path stageDir, List<String> allowedModIds) {
      List<StagedUpdate> result = new ArrayList<>();

      try {
         Files.createDirectories(stageDir);
      } catch (IOException e) {
         UpdateBeacon.LOGGER.error("Cannot create stage directory: {}", e.getMessage());
         return result;
      }

      for (UpdateInfo u : updates) {
         if (u.downloadAvailable() && (allowedModIds.isEmpty() || allowedModIds.contains(u.modId())) && u.jarPath() != null) {
            try {
               Path staged = this.downloadOne(u, stageDir);
               if (staged != null) {
                  result.add(new StagedUpdate(u.modId(), u.displayName(), u.currentVersion(), u.latestVersion(), staged, u.jarPath()));
               }
            } catch (Exception e) {
               UpdateBeacon.LOGGER.warn("Failed to stage {}: {}", u.modId(), e.getMessage());
            }
         }
      }

      return result;
   }

   private static String filenameFromUrl(String url, String fallback) {
      try {
         String path = URI.create(url).getPath();
         String name = path.substring(path.lastIndexOf(47) + 1);
         if (SAFE_JAR_NAME.matcher(name).matches()) {
            return name;
         }
      } catch (Exception var4) {
      }

      return fallback + ".jar";
   }

   private Path downloadOne(UpdateInfo u, Path stageDir) throws Exception {
      if (u.expectedSha512() == null || u.expectedSha512().isBlank()) {
         UpdateBeacon.LOGGER.warn("Modrinth lists no SHA-512 checksum for {} {} -- not downloading it", u.modId(), u.latestVersion());
         return null;
      }

      String filename = filenameFromUrl(u.downloadUrl(), u.modId());
      Path tmp = stageDir.resolve(u.modId() + ".jar.tmp");
      Path dest = stageDir.resolve(filename);

      try {
         HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(u.downloadUrl()))
            .header("User-Agent", "UpdateBeacon/" + UpdateBeacon.VERSION)
            .GET()
            .timeout(Duration.ofSeconds(60L))
            .build();
         HttpResponse<Path> response = this.http.send(request, BodyHandlers.ofFile(tmp));
         if (response.statusCode() != 200) {
            UpdateBeacon.LOGGER.warn("Download of {} returned HTTP {}", u.modId(), response.statusCode());
            return null;
         }

         String actual = HashUtil.sha512(tmp);
         if (!actual.equalsIgnoreCase(u.expectedSha512())) {
            UpdateBeacon.LOGGER.warn("Hash mismatch for {} -- file may be corrupt, discarding", u.modId());
            return null;
         }

         Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
         UpdateBeacon.LOGGER.info("Staged: {} -> {}", u.displayName(), u.latestVersion());
         return dest;
      } finally {
         Files.deleteIfExists(tmp);
      }
   }
}
