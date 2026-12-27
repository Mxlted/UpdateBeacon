package com.finndog.updatebeacon.core;

import com.finndog.updatebeacon.UpdateBeacon;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public class ModrinthClient {
   private static final String API_BASE = "https://api.modrinth.com/v2";
   private final HttpClient http;
   private final String loader;
   private final String gameVersion;

   public ModrinthClient(String loader, String gameVersion) {
      this.loader = loader;
      this.gameVersion = gameVersion;
      this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10L)).build();
   }

   public Map<String, ModrinthClient.VersionData> checkUpdates(List<InstalledMod> hashableMods) throws IOException, InterruptedException {
      if (hashableMods.isEmpty()) {
         return Map.of();
      }

      StringBuilder body = new StringBuilder();
      body.append("{\"hashes\":[");

      for (int i = 0; i < hashableMods.size(); i++) {
         if (i > 0) {
            body.append(',');
         }

         body.append('"').append(hashableMods.get(i).sha512Hash()).append('"');
      }

      body.append("],\"algorithm\":\"sha512\",\"loaders\":[\"").append(this.loader).append("\"],");
      body.append("\"game_versions\":[\"").append(this.gameVersion).append("\"]}");
      HttpRequest request = HttpRequest.newBuilder()
         .uri(URI.create("https://api.modrinth.com/v2/version_files/update"))
         .header("Content-Type", "application/json")
         .header("User-Agent", "UpdateBeacon/" + UpdateBeacon.VERSION + " (https://modrinth.com/mod/update-beacon)")
         .POST(BodyPublishers.ofString(body.toString()))
         .timeout(Duration.ofSeconds(30L))
         .build();
      HttpResponse<String> response = this.http.send(request, BodyHandlers.ofString());
      if (response.statusCode() != 200) {
         throw new IOException("Modrinth API returned " + response.statusCode());
      } else {
         return this.parseVersionMap(response.body(), hashableMods);
      }
   }

   public Map<String, ModrinthClient.VersionData> lookupFiles(List<InstalledMod> hashableMods) throws IOException, InterruptedException {
      if (hashableMods.isEmpty()) {
         return Map.of();
      }

      StringBuilder body = new StringBuilder();
      body.append("{\"hashes\":[");

      for (int i = 0; i < hashableMods.size(); i++) {
         if (i > 0) {
            body.append(',');
         }

         body.append('"').append(hashableMods.get(i).sha512Hash()).append('"');
      }

      body.append("],\"algorithm\":\"sha512\"}");
      HttpRequest request = HttpRequest.newBuilder()
         .uri(URI.create("https://api.modrinth.com/v2/version_files"))
         .header("Content-Type", "application/json")
         .header("User-Agent", "UpdateBeacon/" + UpdateBeacon.VERSION + " (https://modrinth.com/mod/update-beacon)")
         .POST(BodyPublishers.ofString(body.toString()))
         .timeout(Duration.ofSeconds(30L))
         .build();
      HttpResponse<String> response = this.http.send(request, BodyHandlers.ofString());
      if (response.statusCode() != 200) {
         throw new IOException("Modrinth API returned " + response.statusCode());
      } else {
         return this.parseVersionMap(response.body(), hashableMods);
      }
   }

   private Map<String, ModrinthClient.VersionData> parseVersionMap(String json, List<InstalledMod> mods) {
      Map<String, String> hashToModId = new HashMap<>();

      for (InstalledMod mod : mods) {
         if (mod.sha512Hash() != null) {
            hashToModId.put(mod.sha512Hash(), mod.modId());
         }
      }

      Map<String, ModrinthClient.VersionData> result = new HashMap<>();
      int pos = this.skipTo(json, '{', 0);
      if (pos < 0) {
         return result;
      }

      pos++;

      while (pos < json.length()) {
         pos = this.skipWhitespace(json, pos);
         if (pos >= json.length() || json.charAt(pos) == '}' || json.charAt(pos) != '"') {
            break;
         }

         int keyEnd = json.indexOf(34, pos + 1);
         if (keyEnd < 0) {
            break;
         }

         String hash = json.substring(pos + 1, keyEnd);
         pos = keyEnd + 1;
         pos = this.skipTo(json, ':', pos);
         pos = this.skipWhitespace(json, ++pos);
         if (pos >= json.length() || json.charAt(pos) != '{') {
            break;
         }

         int objEnd = this.findObjectEnd(json, pos);
         String versionObj = json.substring(pos, objEnd + 1);
         pos = objEnd + 1;
         String versionId = this.extractString(versionObj, "id");
         String versionNumber = this.extractString(versionObj, "version_number");
         String projectId = this.extractString(versionObj, "project_id");
         String downloadUrl = this.extractFirstFileUrl(versionObj);
         String downloadSha512 = this.extractFirstFileSha512(versionObj);
         Set<String> fileHashes = this.extractFileSha512s(versionObj);
         String changelog = this.extractString(versionObj, "changelog");
         String versionType = this.extractString(versionObj, "version_type");
         List<String> requiredDeps = this.extractRequiredDeps(versionObj);
         String modId = hashToModId.get(hash);
         if (modId != null && versionNumber != null) {
            result.put(
               modId,
               new ModrinthClient.VersionData(
                  versionId, versionNumber, projectId, downloadUrl, fileHashes, downloadSha512, changelog, versionType, requiredDeps
               )
            );
         }

         pos = this.skipWhitespace(json, pos);
         if (pos < json.length() && json.charAt(pos) == ',') {
            pos++;
         }
      }

      return result;
   }

   private List<String> extractRequiredDeps(String json) {
      List<String> deps = new ArrayList<>();
      int idx = json.indexOf("\"dependencies\"");
      if (idx < 0) {
         return deps;
      }

      int arrStart = json.indexOf(91, idx);
      if (arrStart < 0) {
         return deps;
      }

      int arrEnd = this.findArrayEnd(json, arrStart);
      int pos = arrStart + 1;

      while (pos < arrEnd) {
         pos = this.skipWhitespace(json, pos);
         if (pos >= arrEnd || json.charAt(pos) != '{') {
            break;
         }

         int objEnd = this.findObjectEnd(json, pos);
         String depObj = json.substring(pos, objEnd + 1);
         String depType = this.extractString(depObj, "dependency_type");
         String projectId = this.extractString(depObj, "project_id");
         if ("required".equals(depType) && projectId != null && !projectId.isBlank()) {
            deps.add(projectId);
         }

         pos = objEnd + 1;
         pos = this.skipWhitespace(json, pos);
         if (pos < arrEnd && json.charAt(pos) == ',') {
            pos++;
         }
      }

      return deps;
   }

   String extractString(String json, String key) {
      String search = "\"" + key + "\"";
      int idx = json.indexOf(search);
      if (idx < 0) {
         return null;
      }

      idx = json.indexOf(58, idx + search.length());
      if (idx < 0) {
         return null;
      }

      idx = this.skipWhitespace(json, idx + 1);
      if (idx >= json.length()) {
         return null;
      }

      if (json.charAt(idx) != '"') {
         return null;
      }

      idx++;
      StringBuilder sb = new StringBuilder();

      while (idx < json.length()) {
         char c = json.charAt(idx);
         if (c == '\\' && idx + 1 < json.length()) {
            char e = json.charAt(idx + 1);
            switch (e) {
               case '"':
                  sb.append('"');
                  break;
               case '\\':
                  sb.append('\\');
                  break;
               case 'n':
                  sb.append('\n');
                  break;
               case 'r':
                  sb.append('\r');
                  break;
               case 't':
                  sb.append('\t');
                  break;
               default:
                  sb.append(e);
            }

            idx += 2;
         } else {
            if (c == '"') {
               break;
            }

            sb.append(c);
            idx++;
         }
      }

      return sb.toString();
   }

   private String extractFirstFileUrl(String json) {
      String fileObj = this.extractFirstFileObject(json);
      return fileObj != null ? this.extractString(fileObj, "url") : null;
   }

   private String extractFirstFileSha512(String json) {
      String fileObj = this.extractFirstFileObject(json);
      if (fileObj == null) {
         return null;
      }

      int hashesIdx = fileObj.indexOf("\"hashes\"");
      if (hashesIdx < 0) {
         return null;
      }

      int hashObjStart = fileObj.indexOf(123, hashesIdx);
      if (hashObjStart < 0) {
         return null;
      }

      int hashObjEnd = this.findObjectEnd(fileObj, hashObjStart);
      return this.extractString(fileObj.substring(hashObjStart, hashObjEnd + 1), "sha512");
   }

   private String extractFirstFileObject(String json) {
      int filesIdx = json.indexOf("\"files\"");
      if (filesIdx < 0) {
         return null;
      }

      int arrStart = json.indexOf(91, filesIdx);
      if (arrStart < 0) {
         return null;
      }

      int objStart = json.indexOf(123, arrStart);
      if (objStart < 0) {
         return null;
      }

      int objEnd = this.findObjectEnd(json, objStart);
      return json.substring(objStart, objEnd + 1);
   }

   private Set<String> extractFileSha512s(String json) {
      Set<String> hashes = new HashSet<>();
      int filesIdx = json.indexOf("\"files\"");
      if (filesIdx < 0) {
         return hashes;
      }

      int arrStart = json.indexOf(91, filesIdx);
      if (arrStart < 0) {
         return hashes;
      }

      int arrEnd = this.findArrayEnd(json, arrStart);
      int pos = arrStart + 1;

      while (pos < arrEnd) {
         pos = this.skipWhitespace(json, pos);
         if (pos >= arrEnd || json.charAt(pos) != '{') {
            break;
         }

         int objEnd = this.findObjectEnd(json, pos);
         String fileObj = json.substring(pos, objEnd + 1);
         int hashesIdx = fileObj.indexOf("\"hashes\"");
         if (hashesIdx >= 0) {
            int hashObjStart = fileObj.indexOf(123, hashesIdx);
            if (hashObjStart >= 0) {
               int hashObjEnd = this.findObjectEnd(fileObj, hashObjStart);
               String sha512 = this.extractString(fileObj.substring(hashObjStart, hashObjEnd + 1), "sha512");
               if (sha512 != null) {
                  hashes.add(sha512);
               }
            }
         }

         pos = objEnd + 1;
         pos = this.skipWhitespace(json, pos);
         if (pos < arrEnd && json.charAt(pos) == ',') {
            pos++;
         }
      }

      return hashes;
   }

   int findArrayEnd(String s, int start) {
      int depth = 0;
      boolean inString = false;

      for (int i = start; i < s.length(); i++) {
         char c = s.charAt(i);
         if (inString) {
            if (c == '\\') {
               i++;
            } else if (c == '"') {
               inString = false;
            }
         } else if (c == '"') {
            inString = true;
         } else if (c == '[') {
            depth++;
         } else if (c == ']') {
            if (--depth == 0) {
               return i;
            }
         }
      }

      return s.length() - 1;
   }

   int skipWhitespace(String s, int pos) {
      while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
         pos++;
      }

      return pos;
   }

   private int skipTo(String s, char c, int from) {
      for (int i = from; i < s.length(); i++) {
         if (s.charAt(i) == c) {
            return i;
         }
      }

      return -1;
   }

   int findObjectEnd(String s, int start) {
      int depth = 0;
      boolean inString = false;

      for (int i = start; i < s.length(); i++) {
         char c = s.charAt(i);
         if (inString) {
            if (c == '\\') {
               i++;
            } else if (c == '"') {
               inString = false;
            }
         } else if (c == '"') {
            inString = true;
         } else if (c == '{') {
            depth++;
         } else if (c == '}') {
            if (--depth == 0) {
               return i;
            }
         }
      }

      return s.length() - 1;
   }

   public List<UpdateInfo> buildUpdateList(List<InstalledMod> installed, Map<String, ModrinthClient.VersionData> latest) {
      Set<String> installedProjectIds = latest.values()
         .stream()
         .map(ModrinthClient.VersionData::projectId)
         .filter(Objects::nonNull)
         .collect(Collectors.toSet());
      List<UpdateInfo> updates = new ArrayList<>();

      for (InstalledMod mod : installed) {
         ModrinthClient.VersionData data = latest.get(mod.modId());
         if (data != null && !data.fileHashes().contains(mod.sha512Hash())) {
            List<String> unsat = data.requiredDeps().stream().filter(dep -> !installedProjectIds.contains(dep)).toList();
            updates.add(
               UpdateInfo.of(
                  mod,
                  data.versionNumber(),
                  data.downloadUrl(),
                  data.projectId(),
                  data.versionId(),
                  data.downloadSha512(),
                  data.changelog(),
                  data.versionType(),
                  unsat
               )
            );
         }
      }

      return updates;
   }

   public record VersionData(
      String versionId,
      String versionNumber,
      String projectId,
      String downloadUrl,
      Set<String> fileHashes,
      String downloadSha512,
      String changelog,
      String versionType,
      List<String> requiredDeps
   ) {
   }
}
