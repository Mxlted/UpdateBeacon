package com.finndog.updatebeacon.command;

import com.finndog.updatebeacon.UpdateBeacon;
import com.finndog.updatebeacon.UpdateBeaconComponents;
import com.finndog.updatebeacon.core.InstalledMod;
import com.finndog.updatebeacon.core.ModrinthClient;
import com.finndog.updatebeacon.core.UpdateChecker;
import com.finndog.updatebeacon.core.UpdateInfo;
import com.finndog.updatebeacon.downloads.StagedUpdate;
import com.finndog.updatebeacon.downloads.Staging;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.ClickEvent.OpenUrl;
import net.minecraft.server.MinecraftServer;

public class UpdateBeaconCommand {
   /** Identifies the running countdown, so that a cancelled one cannot carry on once a new one has started. */
   private static final AtomicReference<Object> applyCountdown = new AtomicReference<>();

   private static Component notReady() {
      return UpdateBeaconComponents.prefix().append(Component.literal(" Not ready yet.").withStyle(ChatFormatting.RED));
   }

   public static void register(CommandDispatcher<CommandSourceStack> dispatcher, Supplier<UpdateChecker> checkerSupplier, Runnable onReload) {
      SuggestionProvider<CommandSourceStack> updatedMods = SuggestionProviders.serverOnly((server, ctx, builder) -> {
         UpdateChecker c = checkerSupplier.get();
         if (c != null) {
            SuggestionContext.suggest(c.getLastResult().stream().map(UpdateInfo::modId).toList(), builder);
         }

         return builder.buildFuture();
      });
      SuggestionProvider<CommandSourceStack> installedMods = SuggestionProviders.serverOnly((server, ctx, builder) -> {
         UpdateChecker c = checkerSupplier.get();
         if (c != null) {
            SuggestionContext.suggest(c.getLastEnumerated().stream().map(InstalledMod::modId).toList(), builder);
         }

         return builder.buildFuture();
      });
      SuggestionProvider<CommandSourceStack> ignoredMods = SuggestionProviders.serverOnly((server, ctx, builder) -> {
         UpdateChecker c = checkerSupplier.get();
         if (c != null) {
            SuggestionContext.suggest(c.getConfig().ignoredModIds(), builder);
         }

         return builder.buildFuture();
      });
      SuggestionProvider<CommandSourceStack> rollbackableMods = SuggestionProviders.serverOnly((server, ctx, builder) -> {
         UpdateChecker c = checkerSupplier.get();
         if (c != null) {
            SuggestionContext.suggest(c.getAvailableRollbacks(), builder);
         }

         return builder.buildFuture();
      });
      SuggestionProvider<CommandSourceStack> pinnedMods = SuggestionProviders.serverOnly((server, ctx, builder) -> {
         UpdateChecker c = checkerSupplier.get();
         if (c != null) {
            SuggestionContext.suggest(c.getConfig().modPins().keySet(), builder);
         }

         return builder.buildFuture();
      });
      SuggestionProvider<CommandSourceStack> channelValues = SuggestionProviders.serverOnly(
         (server, ctx, builder) -> SuggestionContext.suggest(List.of("release", "beta", "alpha", "any"), builder)
      );
      dispatcher.register(
         Commands.literal("updatebeacon")
            .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
            .then(
               Commands.literal("reload")
                  .executes(
                     ctx -> {
                        onReload.run();
                        ctx.getSource()
                           .sendSuccess(
                              () -> UpdateBeaconComponents.prefix().append(Component.literal(" Config reloaded.").withStyle(ChatFormatting.GREEN)), false
                           );
                        return 1;
                     }
                  )
            )
            .then(
               Commands.literal("check")
                  .executes(
                     ctx -> {
                        UpdateChecker checker = checkerSupplier.get();
                        if (checker == null) {
                           ctx.getSource().sendFailure(notReady());
                           return 0;
                        } else {
                           CommandSourceStack src = ctx.getSource();
                           src.sendSuccess(
                              () -> UpdateBeaconComponents.prefix().append(Component.literal(" Checking for updates...").withStyle(ChatFormatting.GRAY)), false
                           );
                           checker.runAsync(updates -> src.getServer().execute(() -> {
                              for (Component line : UpdateBeaconComponents.updateSummary(updates, checker.getLastEnumerated(), checker.getConfig().modPins())) {
                                 src.sendSuccess(() -> line, false);
                              }
                           }));
                           return 1;
                        }
                     }
                  )
            )
            .then(Commands.literal("list").executes(ctx -> {
               UpdateChecker checker = checkerSupplier.get();
               if (checker == null) {
                  ctx.getSource().sendFailure(notReady());
                  return 0;
               }

               for (Component line : UpdateBeaconComponents.updateSummary(checker.getLastResult(), checker.getLastEnumerated(), checker.getConfig().modPins())) {
                  ctx.getSource().sendSuccess(() -> line, false);
               }

               return 1;
            }))
            .then(
               Commands.literal("info")
                  .then(
                     Commands.argument("modid", StringArgument.word())
                        .suggests(updatedMods)
                        .executes(
                           ctx -> {
                              UpdateChecker checker = checkerSupplier.get();
                              if (checker == null) {
                                 ctx.getSource().sendFailure(notReady());
                                 return 0;
                              }

                              String modId = StringArgument.getString(ctx, "modid");
                              UpdateInfo f = checker.getLastResult().stream().filter(u -> u.modId().equals(modId)).findFirst().orElse(null);
                              if (f == null) {
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> UpdateBeaconComponents.prefix()
                                          .append(Component.literal(" No pending update for: " + modId).withStyle(ChatFormatting.GRAY)),
                                       false
                                    );
                              } else {
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> UpdateBeaconComponents.prefix().append(Component.literal(" " + f.displayName()).withStyle(ChatFormatting.WHITE)),
                                       false
                                    );
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> Component.empty()
                                          .append(Component.literal("  Installed  ").withStyle(ChatFormatting.DARK_GRAY))
                                          .append(Component.literal(f.currentVersion()).withStyle(ChatFormatting.GRAY)),
                                       false
                                    );
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> Component.empty()
                                          .append(Component.literal("  Latest     ").withStyle(ChatFormatting.DARK_GRAY))
                                          .append(Component.literal(f.latestVersion() + "  ").withStyle(ChatFormatting.GREEN))
                                          .append(
                                             Component.literal("[View ^]")
                                                .withStyle(
                                                   s -> s.withColor(ChatFormatting.AQUA)
                                                      .withUnderlined(true)
                                                      .withClickEvent(new OpenUrl(URI.create(f.projectUrl())))
                                                )
                                          ),
                                       false
                                    );
                                 if (f.versionType() != null) {
                                    ctx.getSource()
                                       .sendSuccess(
                                          () -> Component.empty()
                                             .append(Component.literal("  Channel    ").withStyle(ChatFormatting.DARK_GRAY))
                                             .append(Component.literal(f.versionType()).withStyle(ChatFormatting.GRAY)),
                                          false
                                       );
                                 }

                                 for (Component cl : UpdateBeaconComponents.changelogLines(f.changelog())) {
                                    ctx.getSource().sendSuccess(() -> cl, false);
                                 }

                                 for (Component dw : UpdateBeaconComponents.depWarnings(f)) {
                                    ctx.getSource().sendSuccess(() -> dw, false);
                                 }
                              }

                              return 1;
                           }
                        )
                  )
            )
            .then(
               Commands.literal("download")
                  .executes(
                     ctx -> {
                        UpdateChecker checker = checkerSupplier.get();
                        if (checker == null) {
                           ctx.getSource().sendFailure(notReady());
                           return 0;
                        } else {
                           CommandSourceStack src = ctx.getSource();
                           src.sendSuccess(
                              () -> UpdateBeaconComponents.prefix()
                                 .append(Component.literal(" Checking and downloading updates...").withStyle(ChatFormatting.GRAY)),
                              false
                           );
                           checker.downloadAsync(
                              staged -> src.getServer()
                                 .execute(
                                    () -> {
                                       if (staged.isEmpty()) {
                                          boolean noUpdates = checker.getLastResult().isEmpty();
                                          src.sendSuccess(
                                             () -> UpdateBeaconComponents.prefix()
                                                .append(
                                                   Component.literal(
                                                         noUpdates ? " All mods are up to date." : " Nothing downloaded. Mods may not have download URLs."
                                                      )
                                                      .withStyle(ChatFormatting.GRAY)
                                                ),
                                             false
                                          );
                                       } else {
                                          int n = staged.size();
                                          src.sendSuccess(
                                             () -> UpdateBeaconComponents.prefix()
                                                .append(
                                                   Component.literal(" " + n + " update" + (n == 1 ? "" : "s") + " staged -- will apply on next server stop:")
                                                      .withStyle(ChatFormatting.YELLOW)
                                                ),
                                             false
                                          );

                                          for (StagedUpdate s : staged) {
                                             src.sendSuccess(() -> stagedRow(s), false);
                                          }
                                       }
                                    }
                                 )
                           );
                           return 1;
                        }
                     }
                  )
            )
            .then(
               Commands.literal("staged")
                  .executes(
                     ctx -> {
                        UpdateChecker checker = checkerSupplier.get();
                        if (checker == null) {
                           ctx.getSource().sendFailure(notReady());
                           return 0;
                        }

                        List<StagedUpdate> staged = checker.getLastStagedUpdates();
                        if (staged.isEmpty()) {
                           ctx.getSource()
                              .sendSuccess(
                                 () -> UpdateBeaconComponents.prefix().append(Component.literal(" No updates staged.").withStyle(ChatFormatting.GRAY)), false
                              );
                        } else {
                           int n = staged.size();
                           ctx.getSource()
                              .sendSuccess(
                                 () -> UpdateBeaconComponents.prefix()
                                    .append(Component.literal(" " + n + " update" + (n == 1 ? "" : "s") + " staged:").withStyle(ChatFormatting.YELLOW)),
                                 false
                              );

                           for (StagedUpdate s : staged) {
                              ctx.getSource().sendSuccess(() -> stagedRow(s), false);
                           }
                        }

                        return 1;
                     }
                  )
            )
            .then(
               Commands.literal("apply")
                  .executes(ctx -> {
                     UpdateChecker checker = checkerSupplier.get();
                     if (checker == null) {
                        ctx.getSource().sendFailure(notReady());
                        return 0;
                     } else {
                        return applyWithCountdown(ctx.getSource(), checker, checker.getConfig().applyCountdownSeconds());
                     }
                  })
                  .then(Commands.argument("seconds", IntegerArgument.integer(10, 3600)).executes(ctx -> {
                     UpdateChecker checker = checkerSupplier.get();
                     if (checker == null) {
                        ctx.getSource().sendFailure(notReady());
                        return 0;
                     } else {
                        return applyWithCountdown(ctx.getSource(), checker, IntegerArgument.getInteger(ctx, "seconds"));
                     }
                  }))
                  .then(
                     Commands.literal("cancel")
                        .executes(
                           ctx -> {
                              if (applyCountdown.getAndSet(null) != null) {
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> UpdateBeaconComponents.prefix()
                                          .append(Component.literal(" Apply countdown cancelled.").withStyle(ChatFormatting.GREEN)),
                                       false
                                    );
                              } else {
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> UpdateBeaconComponents.prefix()
                                          .append(Component.literal(" No apply countdown is running.").withStyle(ChatFormatting.GRAY)),
                                       false
                                    );
                              }

                              return 1;
                           }
                        )
                  )
            )
            .then(
               Commands.literal("ignore")
                  .then(
                     Commands.argument("modid", StringArgument.word())
                        .suggests(installedMods)
                        .executes(
                           ctx -> {
                              UpdateChecker checker = checkerSupplier.get();
                              if (checker == null) {
                                 ctx.getSource().sendFailure(notReady());
                                 return 0;
                              } else {
                                 String modId = StringArgument.getString(ctx, "modid");
                                 checker.addIgnore(modId);
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> UpdateBeaconComponents.prefix()
                                          .append(Component.literal(" Now ignoring: " + modId).withStyle(ChatFormatting.YELLOW)),
                                       false
                                    );
                                 return 1;
                              }
                           }
                        )
                  )
            )
            .then(
               Commands.literal("unignore")
                  .then(
                     Commands.argument("modid", StringArgument.word())
                        .suggests(ignoredMods)
                        .executes(
                           ctx -> {
                              UpdateChecker checker = checkerSupplier.get();
                              if (checker == null) {
                                 ctx.getSource().sendFailure(notReady());
                                 return 0;
                              } else {
                                 String modId = StringArgument.getString(ctx, "modid");
                                 checker.removeIgnore(modId);
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> UpdateBeaconComponents.prefix()
                                          .append(Component.literal(" No longer ignoring: " + modId).withStyle(ChatFormatting.GREEN)),
                                       false
                                    );
                                 return 1;
                              }
                           }
                        )
                  )
            )
            .then(
               Commands.literal("pin")
                  .then(
                     Commands.argument("modid", StringArgument.word())
                        .suggests(installedMods)
                        .executes(
                           ctx -> {
                              UpdateChecker checker = checkerSupplier.get();
                              if (checker == null) {
                                 ctx.getSource().sendFailure(notReady());
                                 return 0;
                              } else {
                                 String modId = StringArgument.getString(ctx, "modid");
                                 InstalledMod mod = checker.getLastEnumerated().stream().filter(m -> m.modId().equals(modId)).findFirst().orElse(null);
                                 String version = mod != null ? mod.version() : "unknown";
                                 checker.pinMod(modId, version);
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> UpdateBeaconComponents.prefix()
                                          .append(
                                             Component.literal(" Pinned " + modId + " at " + version + ". Updates suppressed.").withStyle(ChatFormatting.AQUA)
                                          ),
                                       false
                                    );
                                 return 1;
                              }
                           }
                        )
                  )
            )
            .then(
               Commands.literal("unpin")
                  .then(
                     Commands.argument("modid", StringArgument.word())
                        .suggests(pinnedMods)
                        .executes(
                           ctx -> {
                              UpdateChecker checker = checkerSupplier.get();
                              if (checker == null) {
                                 ctx.getSource().sendFailure(notReady());
                                 return 0;
                              } else {
                                 String modId = StringArgument.getString(ctx, "modid");
                                 checker.unpinMod(modId);
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> UpdateBeaconComponents.prefix()
                                          .append(Component.literal(" Unpinned " + modId + ". Updates will be reported again.").withStyle(ChatFormatting.GREEN)),
                                       false
                                    );
                                 return 1;
                              }
                           }
                        )
                  )
            )
            .then(
               Commands.literal("channel")
                  .then(
                     Commands.argument("modid", StringArgument.word())
                        .suggests(installedMods)
                        .then(
                           Commands.argument("channel", StringArgument.word())
                              .suggests(channelValues)
                              .executes(
                                 ctx -> {
                                    UpdateChecker checker = checkerSupplier.get();
                                    if (checker == null) {
                                       ctx.getSource().sendFailure(notReady());
                                       return 0;
                                    }

                                    String modId = StringArgument.getString(ctx, "modid");
                                    String channel = StringArgument.getString(ctx, "channel");
                                    if (channel.equalsIgnoreCase("any")) {
                                       checker.clearChannel(modId);
                                       ctx.getSource()
                                          .sendSuccess(
                                             () -> UpdateBeaconComponents.prefix()
                                                .append(Component.literal(" Cleared channel policy for " + modId + ".").withStyle(ChatFormatting.GREEN)),
                                             false
                                          );
                                    } else if (!channel.equalsIgnoreCase("release") && !channel.equalsIgnoreCase("beta") && !channel.equalsIgnoreCase("alpha")) {
                                       ctx.getSource()
                                          .sendFailure(
                                             UpdateBeaconComponents.prefix()
                                                .append(Component.literal(" Invalid channel. Use: release, beta, alpha, any").withStyle(ChatFormatting.RED))
                                          );
                                    } else {
                                       checker.setChannel(modId, channel.toLowerCase());
                                       ctx.getSource()
                                          .sendSuccess(
                                             () -> UpdateBeaconComponents.prefix()
                                                .append(
                                                   Component.literal(" " + modId + " channel set to: " + channel.toLowerCase()).withStyle(ChatFormatting.AQUA)
                                                ),
                                             false
                                          );
                                    }

                                    return 1;
                                 }
                              )
                        )
                  )
            )
            .then(
               Commands.literal("rollback")
                  .then(
                     Commands.argument("modid", StringArgument.word())
                        .suggests(rollbackableMods)
                        .executes(
                           ctx -> {
                              UpdateChecker checker = checkerSupplier.get();
                              if (checker == null) {
                                 ctx.getSource().sendFailure(notReady());
                                 return 0;
                              }

                              String modId = StringArgument.getString(ctx, "modid");
                              if (checker.rollback(modId)) {
                                 ctx.getSource()
                                    .sendSuccess(
                                       () -> UpdateBeaconComponents.prefix()
                                          .append(
                                             Component.literal(" Rollback staged for " + modId + " -- will apply on next server stop.")
                                                .withStyle(ChatFormatting.YELLOW)
                                          ),
                                       false
                                    );
                              } else {
                                 ctx.getSource()
                                    .sendFailure(
                                       UpdateBeaconComponents.prefix()
                                          .append(Component.literal(" No backup found for: " + modId).withStyle(ChatFormatting.RED))
                                    );
                              }

                              return 1;
                           }
                        )
                  )
            )
            .then(
               Commands.literal("scan")
                  .executes(
                     ctx -> {
                        UpdateChecker checker = checkerSupplier.get();
                        if (checker == null) {
                           ctx.getSource().sendFailure(notReady());
                           return 0;
                        } else if (checker.getLastEnumerated().isEmpty()) {
                           ctx.getSource()
                              .sendFailure(
                                 UpdateBeaconComponents.prefix()
                                    .append(Component.literal(" No mods enumerated yet. Run /updatebeacon check first.").withStyle(ChatFormatting.RED))
                              );
                           return 0;
                        } else {
                           CommandSourceStack src = ctx.getSource();
                           src.sendSuccess(
                              () -> UpdateBeaconComponents.prefix().append(Component.literal(" Scanning mod integrity...").withStyle(ChatFormatting.GRAY)),
                              false
                           );
                           checker.scanAsync(
                              recognized -> src.getServer()
                                 .execute(
                                    () -> {
                                       List<InstalledMod> all = checker.getLastEnumerated();
                                       src.sendSuccess(
                                          () -> UpdateBeaconComponents.prefix()
                                             .append(Component.literal(" Integrity scan -- " + all.size() + " mods:").withStyle(ChatFormatting.YELLOW)),
                                          false
                                       );

                                       for (InstalledMod mod : all) {
                                          ModrinthClient.VersionData data = recognized.get(mod.modId());
                                          if (data != null) {
                                             src.sendSuccess(
                                                () -> Component.empty()
                                                   .append(Component.literal("  [OK] ").withStyle(ChatFormatting.GREEN))
                                                   .append(Component.literal(mod.displayName()).withStyle(ChatFormatting.WHITE))
                                                   .append(
                                                      Component.literal(" v" + data.versionNumber() + " -- verified on Modrinth")
                                                         .withStyle(ChatFormatting.DARK_GRAY)
                                                   ),
                                                false
                                             );
                                          } else {
                                             src.sendSuccess(
                                                () -> Component.empty()
                                                   .append(Component.literal("  [?]  ").withStyle(ChatFormatting.GRAY))
                                                   .append(Component.literal(mod.displayName()).withStyle(ChatFormatting.WHITE))
                                                   .append(Component.literal(" -- not on Modrinth").withStyle(ChatFormatting.DARK_GRAY)),
                                                false
                                             );
                                          }
                                       }
                                    }
                                 )
                           );
                           return 1;
                        }
                     }
                  )
            )
      );
   }

   private static int applyWithCountdown(CommandSourceStack src, UpdateChecker checker, int delaySeconds) {
      List<StagedUpdate> staged = checker.getLastStagedUpdates();
      Object countdownId = new Object();
      if (staged.isEmpty()) {
         src.sendFailure(
            UpdateBeaconComponents.prefix().append(Component.literal(" No staged updates. Run /updatebeacon download first.").withStyle(ChatFormatting.RED))
         );
         return 0;
      } else if (!applyCountdown.compareAndSet(null, countdownId)) {
         src.sendFailure(
            UpdateBeaconComponents.prefix()
               .append(
                  Component.literal(" An apply countdown is already in progress. Use /updatebeacon apply cancel to stop it.").withStyle(ChatFormatting.RED)
               )
         );
         return 0;
      } else {
         int n = staged.size();
         MinecraftServer server = src.getServer();
         broadcast(
            server,
            Component.literal("[UpdateBeacon] ")
               .withStyle(ChatFormatting.GOLD)
               .append(
                  Component.literal(n + " mod update" + (n == 1 ? "" : "s") + " will be applied. Server restarting in " + formatTime(delaySeconds) + ".")
                     .withStyle(ChatFormatting.YELLOW)
               )
         );
         Thread countdown = new Thread(
            () -> {
               try {
                  long targetMs = System.currentTimeMillis() + delaySeconds * 1000L;
                  int[] milestones = new int[]{20, 10, 5, 4, 3, 2, 1};

                  for (int m : milestones) {
                     if (delaySeconds > m) {
                        long fireAt = targetMs - m * 1000L;
                        long sleepMs = fireAt - System.currentTimeMillis();
                        if (sleepMs > 0L) {
                           sleepInterruptible(sleepMs);
                        }

                        if (applyCountdown.get() != countdownId) {
                           return;
                        }

                        String unit = m == 1 ? "second" : "seconds";
                        broadcast(
                           server,
                           Component.literal("[UpdateBeacon] ")
                              .withStyle(ChatFormatting.GOLD)
                              .append(Component.literal("Restarting in " + m + " " + unit + "!").withStyle(ChatFormatting.RED))
                        );
                     }
                  }

                  long remaining = targetMs - System.currentTimeMillis();
                  if (remaining > 0L) {
                     sleepInterruptible(remaining);
                  }

                  if (applyCountdown.get() == countdownId) {
                     restartOrHalt(server, checker);
                  }
               } catch (InterruptedException var18) {
               } finally {
                  applyCountdown.compareAndSet(countdownId, null);
               }
            },
            "updatebeacon-apply-countdown"
         );
         countdown.setDaemon(true);
         countdown.start();
         src.sendSuccess(
            () -> UpdateBeaconComponents.prefix()
               .append(Component.literal(" Countdown started. Use /updatebeacon apply cancel to abort.").withStyle(ChatFormatting.GRAY)),
            false
         );
         return 1;
      }
   }

   private static void restartOrHalt(MinecraftServer server, UpdateChecker checker) {
      Path serverDir = checker.getServerDir();
      if (serverDir != null) {
         serverDir = serverDir.toAbsolutePath().normalize();
      }

      List<StagedUpdate> staged = checker.getLastStagedUpdates();
      boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
      Path startScript = null;
      if (serverDir != null) {
         String[] names = win
            ? new String[]{"run.bat", "start.bat", "restart.bat", "startup.bat"}
            : new String[]{"run.sh", "start.sh", "restart.sh", "startup.sh"};

         for (String n : names) {
            Path p = serverDir.resolve(n);
            if (Files.exists(p)) {
               startScript = p;
               break;
            }
         }
      }

      if (serverDir != null && !staged.isEmpty()) {
         try {
            Path mbDir = serverDir.resolve(".updatebeacon");
            Files.createDirectories(mbDir);
            long pid = ProcessHandle.current().pid();
            Path backupDir = mbDir.resolve("backup");
            boolean doBackup = checker.getConfig().downloadBackup();
            if (win) {
               StringBuilder sb = new StringBuilder("@echo off\r\n");
               sb.append(":wait\r\n");
               // Not "find": if the server was started from Git Bash, that is Git's Unix tool, and the script would not wait.
               sb.append("tasklist /FI \"PID eq ").append(pid).append("\" 2>NUL | findstr /I \"").append(pid).append("\" >NUL\r\n");
               sb.append("if not errorlevel 1 (\r\n    timeout /t 1 /nobreak >nul\r\n    goto wait\r\n)\r\n");
               if (doBackup) {
                  sb.append("if not exist \"").append(backupDir.toAbsolutePath()).append("\" mkdir \"").append(backupDir.toAbsolutePath()).append("\"\r\n");
               }

               for (StagedUpdate s : staged) {
                  String st = s.stagedJar().toAbsolutePath().toString();
                  String or = s.originalJar().toAbsolutePath().toString();
                  Path targetJar = s.originalJar().getParent().resolve(s.stagedJar().getFileName());
                  String tg = targetJar.toAbsolutePath().toString();
                  sb.append("if exist \"").append(st).append("\" (\r\n");
                  if (doBackup) {
                     String bk = Staging.backupPath(backupDir, s).toAbsolutePath().toString();
                     sb.append("    if exist \"").append(or).append("\" copy /y \"").append(or).append("\" \"").append(bk).append("\" >nul\r\n");
                  }

                  sb.append("    if exist \"").append(or).append("\" del \"").append(or).append("\"\r\n");
                  sb.append("    move /y \"").append(st).append("\" \"").append(tg).append("\"\r\n");
                  sb.append(")\r\n");
               }

               if (startScript != null) {
                  sb.append("cd /d \"").append(serverDir.toAbsolutePath()).append("\"\r\n");
                  String scriptName = startScript.getFileName().toString();
                  String launchArgs = scriptName.equalsIgnoreCase("run.bat") ? " nogui" : "";
                  sb.append("call \"").append(startScript.toAbsolutePath()).append("\"").append(launchArgs).append("\r\n");
               }

               Path script = mbDir.resolve("do-restart.bat");
               // Batch files expand %, which the names of installed jars can contain (for example %2B).
               Files.writeString(script, sb.toString().replace("%", "%%"));
               new ProcessBuilder("cmd", "/c", "start", "\"UpdateBeacon\"", "/min", script.toAbsolutePath().toString()).directory(serverDir.toFile()).start();
            } else {
               StringBuilder sb = new StringBuilder("#!/bin/sh\n");
               sb.append("while kill -0 ").append(pid).append(" 2>/dev/null; do sleep 1; done\n");
               if (doBackup) {
                  sb.append("mkdir -p \"").append(backupDir.toAbsolutePath()).append("\"\n");
               }

               for (StagedUpdate s : staged) {
                  String st = s.stagedJar().toAbsolutePath().toString();
                  String or = s.originalJar().toAbsolutePath().toString();
                  Path targetJar = s.originalJar().getParent().resolve(s.stagedJar().getFileName());
                  String tg = targetJar.toAbsolutePath().toString();
                  sb.append("if [ -f \"").append(st).append("\" ]; then\n");
                  if (doBackup) {
                     String bk = Staging.backupPath(backupDir, s).toAbsolutePath().toString();
                     sb.append("    [ -f \"").append(or).append("\" ] && cp \"").append(or).append("\" \"").append(bk).append("\"\n");
                  }

                  sb.append("    rm -f \"").append(or).append("\"\n");
                  sb.append("    mv \"").append(st).append("\" \"").append(tg).append("\"\n");
                  sb.append("fi\n");
               }

               if (startScript != null) {
                  sb.append("exec \"").append(startScript.toAbsolutePath()).append("\"\n");
               }

               Path script = mbDir.resolve("do-restart.sh");
               Files.writeString(script, sb.toString());
               script.toFile().setExecutable(true);
               new ProcessBuilder("sh", script.toAbsolutePath().toString()).directory(serverDir.toFile()).start();
            }

            UpdateBeacon.LOGGER.info("[UpdateBeacon] Apply/restart script queued (PID {}).", pid);
         } catch (Exception e) {
            UpdateBeacon.LOGGER.warn("[UpdateBeacon] Could not write restart script: {}", e.getMessage());
            if (startScript != null) {
               launchScript(serverDir, startScript, win);
            }
         }
      } else if (startScript != null) {
         launchScript(serverDir, startScript, win);
      } else {
         UpdateBeacon.LOGGER.info("[UpdateBeacon] No restart script found -- stopping server.");
      }

      server.execute(() -> server.halt(false));
   }

   private static void launchScript(Path serverDir, Path script, boolean win) {
      try {
         if (win) {
            new ProcessBuilder("cmd", "/c", "start", "\"UpdateBeacon Restart\"", "/min", script.toAbsolutePath().toString())
               .directory(serverDir.toFile())
               .start();
         } else {
            new ProcessBuilder("sh", script.toAbsolutePath().toString()).directory(serverDir.toFile()).start();
         }

         UpdateBeacon.LOGGER.info("[UpdateBeacon] Restart queued via {}", script.getFileName());
      } catch (Exception e) {
         UpdateBeacon.LOGGER.warn("[UpdateBeacon] Could not exec restart script: {}", e.getMessage());
      }
   }

   private static void sleepInterruptible(long ms) throws InterruptedException {
      if (ms > 0L) {
         Thread.sleep(ms);
      }
   }

   private static void broadcast(MinecraftServer server, Component msg) {
      server.execute(() -> server.getPlayerList().broadcastSystemMessage(msg, false));
   }

   private static String formatTime(int seconds) {
      if (seconds >= 60) {
         int m = seconds / 60;
         int s = seconds % 60;
         return s > 0 ? m + "m " + s + "s" : m + " minute" + (m == 1 ? "" : "s");
      } else {
         return seconds + " seconds";
      }
   }

   private static MutableComponent stagedRow(StagedUpdate s) {
      return Component.empty()
         .append(Component.literal("  > ").withStyle(ChatFormatting.DARK_AQUA))
         .append(Component.literal(s.displayName()).withStyle(ChatFormatting.WHITE))
         .append(Component.literal("  " + s.currentVersion()).withStyle(ChatFormatting.GRAY))
         .append(Component.literal(" -> ").withStyle(ChatFormatting.DARK_GRAY))
         .append(Component.literal(s.latestVersion()).withStyle(ChatFormatting.GREEN));
   }
}
