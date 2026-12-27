package com.finndog.updatebeacon.fabric;

import com.finndog.updatebeacon.core.InstalledMod;
import com.finndog.updatebeacon.core.ModEnumerator;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin.Kind;

public class FabricModEnumerator implements ModEnumerator {
   @Override
   public List<InstalledMod> enumerate() {
      List<InstalledMod> mods = new ArrayList<>();

      for (ModContainer container : FabricLoader.getInstance().getAllMods()) {
         String id = container.getMetadata().getId();
         if (!ModEnumerator.isSkipped(id) && container.getOrigin().getKind() == Kind.PATH) {
            String name = container.getMetadata().getName();
            String version = container.getMetadata().getVersion().getFriendlyString();
            Path jarPath = container.getOrigin().getPaths().stream().filter(p -> p.toString().endsWith(".jar")).findFirst().orElse(null);
            mods.add(new InstalledMod(id, name, version, jarPath, null));
         }
      }

      return mods;
   }

   @Override
   public String loaderName() {
      return "fabric";
   }
}
