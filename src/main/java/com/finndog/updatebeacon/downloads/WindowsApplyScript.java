package com.finndog.updatebeacon.downloads;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Installs staged jars on Windows. The running server holds its jars open there, so a batch file waits until the process has
 * ended and replaces them then.
 */
public final class WindowsApplyScript {
   private WindowsApplyScript() {
   }

   /** @param startScript run afterwards to start the server again, or null to leave it stopped */
   public static void start(Path serverDir, List<StagedUpdate> staged, Path backupDir, boolean keepBackup, Path startScript) throws IOException {
      long pid = ProcessHandle.current().pid();
      List<String> lines = new ArrayList<>();
      lines.add("@echo off");
      // The jar paths below are UTF-8. The start script need not be, so it gets the console's own code page back.
      lines.add("for /f \"tokens=2 delims=:.\" %%c in ('chcp') do set \"UPDATEBEACON_CP=%%c\"");
      lines.add("chcp 65001 >nul");
      lines.add(":wait");
      // Not "find": if the server was started from Git Bash, that is Git's Unix tool, and the script would not wait.
      lines.add("tasklist /FI \"PID eq " + pid + "\" 2>NUL | findstr /I \"" + pid + "\" >NUL");
      lines.add("if not errorlevel 1 (");
      lines.add("    timeout /t 1 /nobreak >nul");
      lines.add("    goto wait");
      lines.add(")");
      if (keepBackup) {
         lines.add("if not exist " + quote(backupDir) + " mkdir " + quote(backupDir));
      }

      for (StagedUpdate s : staged) {
         String oldJar = quote(s.originalJar());
         String newJar = quote(s.stagedJar());
         String target = quote(s.originalJar().getParent().resolve(s.stagedJar().getFileName()));
         lines.add("if exist " + newJar + " (");
         if (keepBackup) {
            String backup = quote(Staging.backupPath(backupDir, s));
            lines.add("    copy /y " + oldJar + " " + backup + " >nul && del " + oldJar);
            lines.add("    if exist " + oldJar + " del " + backup);
         } else {
            lines.add("    del " + oldJar);
         }

         // If the old jar could not be backed up or deleted, keep it. The folder must not end up with two versions of a mod.
         lines.add("    if not exist " + oldJar + " move /y " + newJar + " " + target + " >nul");
         lines.add(")");
      }

      if (startScript != null) {
         String name = startScript.getFileName().toString();
         lines.add("chcp %UPDATEBEACON_CP% >nul");
         // "exit" is on the same line because the restarted server can replace this file while it is still running in here.
         lines.add("call \".\\" + name + "\"" + (name.equalsIgnoreCase("run.bat") ? " nogui" : "") + " & exit /b");
      } else {
         lines.add("exit 0");
      }

      Path dir = serverDir.resolve(".updatebeacon");
      Files.createDirectories(dir);
      Files.writeString(dir.resolve("do-restart.bat"), String.join("\r\n", lines) + "\r\n");
      // Relative to the server folder, whose own path can contain characters that are special to cmd, such as &.
      new ProcessBuilder("cmd", "/c", "start", "\"UpdateBeacon\"", "/min", ".updatebeacon\\do-restart.bat").directory(serverDir.toFile()).start();
   }

   /** Batch files expand %, which the names of installed jars can contain (for example %2B). */
   private static String quote(Path path) {
      return "\"" + path.toAbsolutePath().toString().replace("%", "%%") + "\"";
   }
}
