package com.finndog.updatebeacon.util;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;

public final class HashUtil {
   private HashUtil() {
   }

   public static String sha512(Path path) throws Exception {
      byte[] bytes = Files.readAllBytes(path);
      MessageDigest digest = MessageDigest.getInstance("SHA-512");
      byte[] hash = digest.digest(bytes);
      StringBuilder hex = new StringBuilder();

      for (byte b : hash) {
         hex.append(String.format("%02x", b));
      }

      return hex.toString();
   }
}
