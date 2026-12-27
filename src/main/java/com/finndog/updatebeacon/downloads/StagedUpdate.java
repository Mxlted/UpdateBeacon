package com.finndog.updatebeacon.downloads;

import java.nio.file.Path;

public record StagedUpdate(String modId, String displayName, String currentVersion, String latestVersion, Path stagedJar, Path originalJar) {
}
