package com.finndog.updatebeacon.downloads;

import java.nio.file.Path;

public record StagedUpdate(String modId, String displayName, String currentVersion, String latestVersion, Path stagedJar, Path originalJar) {
   /** The latest version of a rollback, whose real version is not known. */
   public static final String PREVIOUS = "previous";

   public boolean isRollback() {
      return PREVIOUS.equals(this.latestVersion);
   }
}
