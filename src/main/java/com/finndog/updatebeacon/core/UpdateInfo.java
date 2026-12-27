package com.finndog.updatebeacon.core;

import java.nio.file.Path;
import java.util.List;

public record UpdateInfo(
   String modId,
   String displayName,
   String currentVersion,
   String latestVersion,
   String downloadUrl,
   String projectUrl,
   boolean downloadAvailable,
   Path jarPath,
   String expectedSha512,
   String changelog,
   UpdateSource source,
   String versionType,
   List<String> unsatisfiedDeps
) {
   public static UpdateInfo of(
      InstalledMod mod,
      String latestVersion,
      String downloadUrl,
      String projectId,
      String versionId,
      String expectedSha512,
      String changelog,
      String versionType,
      List<String> unsatisfiedDeps
   ) {
      boolean available = downloadUrl != null && !downloadUrl.isBlank();
      String base = "https://modrinth.com/mod/" + projectId;
      String url = versionId != null && !versionId.isBlank() ? base + "/version/" + versionId : base;
      return new UpdateInfo(
         mod.modId(),
         mod.displayName(),
         mod.version(),
         latestVersion,
         downloadUrl,
         url,
         available,
         mod.jarPath(),
         expectedSha512,
         changelog,
         UpdateSource.MODRINTH,
         versionType,
         unsatisfiedDeps != null ? unsatisfiedDeps : List.of()
      );
   }
}
