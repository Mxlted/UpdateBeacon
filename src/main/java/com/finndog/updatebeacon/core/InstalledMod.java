package com.finndog.updatebeacon.core;

import java.nio.file.Path;

public record InstalledMod(String modId, String displayName, String version, Path jarPath, String sha512Hash) {
   public boolean isHashable() {
      return this.jarPath != null && this.sha512Hash != null;
   }
}
