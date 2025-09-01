package com.mas6y6.simpleResourcepackHoster;

import com.mojang.brigadier.tree.LiteralCommandNode;
import com.sun.net.httpserver.HttpServer;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.logging.Logger;

public final class SimpleResourcepackHoster extends JavaPlugin implements Listener {

    private HttpServer httpServer;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Bukkit.getPluginManager().registerEvents(this, this);

        reloadPlugin();

        this.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            LiteralCommandNode<CommandSourceStack> build = Commands.literal("sprh")
                    .then(Commands.literal("reload").executes((context) -> {
                        reloadPlugin();

                        return 0;
                    }))
                    .build();

            commands.registrar().register(build);
        });

        getLogger().info("Simple Resource Pack Hoster enabled!");
    }

    @Override
    public void onDisable() {
        stopHttpServer();
        getLogger().info("Simple Resource Pack Hoster disabled!");
    }

    /**
     * Reloads the plugin: config, SHA1 hash, and HTTP server
     */
    public void reloadPlugin() {
        reloadConfig();

        Logger logger = getLogger();
        String host = getConfig().getString("host");
        int port = getConfig().getInt("port");
        String packPath = getConfig().getString("resourcepack.path");

        File resourcePackFile = new File(getDataFolder().getParentFile(), packPath);

        if (!resourcePackFile.exists()) {
            logger.severe("Resource pack file not found at: " + resourcePackFile.getAbsolutePath());
            return;
        }

        String currentHash = getConfig().getString("resourcepack.hash");
        String newHash = generateSHA1(resourcePackFile);

        if (currentHash == null || currentHash.isEmpty() || !currentHash.equalsIgnoreCase(newHash)) {
            getConfig().set("resourcepack.hash", newHash);
            saveConfig();
            logger.info("Generated new SHA1 hash for resource pack: " + newHash);
        } else {
            logger.info("Resource pack unchanged, keeping existing hash: " + currentHash);
        }

        stopHttpServer();
        startHttpServer(host, port, resourcePackFile);

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!getConfig().getBoolean("resourcepack.autoLoadToPlayer", true)) continue;

            sendPackToPlayer(player, host, port);
        }
    }

    private void startHttpServer(String host, int port, File resourcePackFile) {
        try {
            httpServer = HttpServer.create(new InetSocketAddress(host, port), 0);
            getLogger().info("HTTP server started at http://" + host + ":" + port);

            httpServer.createContext("/", exchange -> {
                if (!resourcePackFile.exists()) {
                    String msg = "Resource pack not found.";
                    exchange.sendResponseHeaders(404, msg.length());
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(msg.getBytes());
                    }
                    return;
                }

                exchange.getResponseHeaders().set("Content-Type", "application/zip");
                exchange.sendResponseHeaders(200, resourcePackFile.length());
                try (OutputStream os = exchange.getResponseBody()) {
                    Files.copy(resourcePackFile.toPath(), os);
                }
            });

            httpServer.setExecutor(null);
            httpServer.start();
        } catch (IOException e) {
            getLogger().severe("Failed to start HTTP server: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void stopHttpServer() {
        if (httpServer != null) {
            httpServer.stop(0);
            getLogger().info("HTTP server stopped.");
        }
    }

    public String generateSHA1(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] buffer = new byte[8192];
            int len;
            while ((len = fis.read(buffer)) != -1) {
                sha1.update(buffer, 0, len);
            }
            return HexFormat.of().formatHex(sha1.digest());
        } catch (Exception e) {
            getLogger().severe("Failed to generate SHA1 hash for: " + file.getPath());
            e.printStackTrace();
            return "";
        }
    }

    private void sendPackToPlayer(Player player, String host, int port) {
        String urlConfig = getConfig().getString("url");
        String url = (urlConfig == null || urlConfig.isEmpty())
                ? "http://" + host + ":" + port + "/"
                : urlConfig;

        String hashHex = getConfig().getString("resourcepack.hash");
        if (hashHex == null || hashHex.isEmpty()) {
            getLogger().warning("No hash found when sending resource pack to " + player.getName());
            player.setResourcePack(url);
            return;
        }

        try {
            byte[] hashBytes = HexFormat.of().parseHex(hashHex);
            player.setResourcePack(url, hashBytes);
        } catch (IllegalArgumentException e) {
            getLogger().severe("Invalid hash format for resource pack: " + hashHex);
            player.setResourcePack(url);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!getConfig().getBoolean("resourcepack.autoLoadToPlayer", true)) return;

        sendPackToPlayer(event.getPlayer(),
                getConfig().getString("host"),
                getConfig().getInt("port"));
    }
}
