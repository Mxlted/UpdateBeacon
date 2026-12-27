package com.finndog.updatebeacon.core;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public interface ModEnumerator {
   Set<String> SKIP_IDS = Set.of(
      "minecraft", "java", "fabricloader", "fabric", "fabric-api-base", "forge", "neoforge", "neoforgeloader", "mixinextras", "mixin"
   );
   Pattern FABRIC_API_SUBMOD = Pattern.compile("fabric-.*-v\\d+");

   static boolean isSkipped(String id) {
      return SKIP_IDS.contains(id) || FABRIC_API_SUBMOD.matcher(id).matches();
   }

   List<InstalledMod> enumerate();

   String loaderName();
}
