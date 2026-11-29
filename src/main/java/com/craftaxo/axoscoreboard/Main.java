package com.craftaxo.axoscoreboard;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.*;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class Main extends JavaPlugin implements Listener, CommandExecutor {

    private File statsFile;
    private FileConfiguration statsConfig;
    private static Economy economy = null;
    
    private final Map<UUID, String[]> lastLines = new HashMap<>();
    private final Set<UUID> disabledScoreboards = new HashSet<>();
    private int animationFrame = 0;

    @Override
    public void onEnable() {
        createStatsFile();
        getServer().getPluginManager().registerEvents(this, this);

        if (getCommand("axoscoreboard") != null) {
            getCommand("axoscoreboard").setExecutor(this);
        }

        if (!setupEconomy()) {
            getLogger().info("Vault ekonomisi bulunamadi, para kismi devre disi kalacak!");
        }

        Bukkit.getScheduler().runTaskTimer(this, this::updateScoreboards, 0L, 20L);
        getLogger().info("AxoScoreboard tam özellikli olarak aktif edildi!");
    }

    @Override
    public void onDisable() {
        getLogger().info("AxoScoreboard devredisi birakildi.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player) {
            Player player = (Player) sender;
            UUID uuid = player.getUniqueId();
            if (disabledScoreboards.contains(uuid)) {
                disabledScoreboards.remove(uuid);
                setupScoreboard(player);
                player.sendMessage(ChatColor.GREEN + "Scoreboard açıldı!");
            } else {
                disabledScoreboards.add(uuid);
                player.setScoreboard(Bukkit.getScoreboardManager().getNewScoreboard());
                player.sendMessage(ChatColor.RED + "Scoreboard kapatıldı!");
            }
            return true;
        }
        return false;
    }

    private boolean setupEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) {
            return false;
        }
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            return false;
        }
        economy = rsp.getProvider();
        return economy != null;
    }

    private void createStatsFile() {
        statsFile = new File(getDataFolder(), "stats.yml");
        if (!statsFile.exists()) {
            try {
                getDataFolder().mkdirs();
                statsFile.createNewFile();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        statsConfig = YamlConfiguration.loadConfiguration(statsFile);
    }

    private void saveStats() {
        try {
            statsConfig.save(statsFile);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private String formatMoney(double amount) {
        if (!Double.isFinite(amount) || amount < 0) return "0";
        String[] suffixes = {"", "k", "m", "b", "t", "qa", "qi"};
        int tier = 0;
        double value = amount;
        while (value >= 1000.0 && tier < suffixes.length - 1) { value /= 1000.0; tier++; }
        if (tier == 0) return String.format(java.util.Locale.US, "%.0f", value);
        double rounded = Math.round(value * 10.0) / 10.0;
        if (rounded >= 1000.0 && tier < suffixes.length - 1) { rounded /= 1000.0; tier++; }
        String number = rounded == Math.floor(rounded)
                ? String.format(java.util.Locale.US, "%.0f", rounded)
                : String.format(java.util.Locale.US, "%.1f", rounded);
        return number + suffixes[tier];
    }

    private int safeSplitIndex(String value, int requested) {
        int cut = Math.min(requested, value.length());
        if (cut > 0 && value.charAt(cut - 1) == '§') cut--;

        int searchFrom = Math.max(0, cut - 14);
        for (int i = searchFrom; i < cut; i++) {
            if (value.charAt(i) == '§' && i + 1 < value.length()
                    && (value.charAt(i + 1) == 'x' || value.charAt(i + 1) == 'X')) {
                int hexEnd = Math.min(i + 14, value.length());
                if (cut > i && cut < hexEnd) {
                    cut = i;
                }
                break;
            }
        }
        return Math.max(0, cut);
    }

    private String[] splitLine(String line) {
        String safe = line == null ? "" : line;
        if (safe.length() > 128) safe = safe.substring(0, safeSplitIndex(safe, 128));

        int firstEnd = safeSplitIndex(safe, 64);
        String prefix = safe.substring(0, firstEnd);
        String remainder = safe.substring(firstEnd);

        int secondEnd = safeSplitIndex(remainder, 64);
        String suffix = remainder.substring(0, secondEnd);

        if (!suffix.isEmpty()) {
            String colors = ChatColor.getLastColors(prefix);
            if (!colors.isEmpty()) suffix = colors + suffix;
            if (suffix.length() > 64) suffix = suffix.substring(0, safeSplitIndex(suffix, 64));
        }
        return new String[]{prefix, "", suffix};
    }

    private void renderLines(Scoreboard board, Objective objective, String[] lines) {
        for (Team oldTeam : new java.util.ArrayList<>(board.getTeams())) {
            if (oldTeam.getName().startsWith("axoLine")) {
                oldTeam.unregister();
            }
        }

        ChatColor[] uniqueCodes = ChatColor.values();
        if (lines.length > uniqueCodes.length) {
            getLogger().warning("Scoreboard satir sayisi kapasiteyi asti: " + lines.length);
        }

        for (int i = 0; i < lines.length; i++) {
            String[] parts = splitLine(lines[i]);
            String entry = uniqueCodes[i % uniqueCodes.length].toString();

            Team team = board.registerNewTeam("axoLine" + i);
            team.setPrefix(parts[0]);
            team.setSuffix(parts[2]);
            
            if (!team.hasEntry(entry)) {
                team.addEntry(entry);
            }
            
            Score score = objective.getScore(entry);
            int targetScore = lines.length - i;
            if (score.getScore() != targetScore) {
                score.setScore(targetScore);
            }
        }

        // Artık kullanılmayan eski entry'leri temizle
        for (String oldEntry : board.getEntries()) {
            boolean active = false;
            for (int i = 0; i < uniqueCodes.length && i < lines.length; i++) {
                if (uniqueCodes[i % uniqueCodes.length].toString().equals(oldEntry)) {
                    active = true;
                    break;
                }
            }
            if (!active) {
                board.resetScores(oldEntry);
            }
        }
    }

    private int getKills(Player player) {
        return statsConfig.getInt("stats." + player.getUniqueId() + ".kills", 0);
    }

    private int getDeaths(Player player) {
        return statsConfig.getInt("stats." + player.getUniqueId() + ".deaths", 0);
    }

    private void addKill(Player player) {
        int current = getKills(player);
        statsConfig.set("stats." + player.getUniqueId() + ".kills", current + 1);
        saveStats();
    }

    private void addDeath(Player player) {
        int current = getDeaths(player);
        statsConfig.set("stats." + player.getUniqueId() + ".deaths", current + 1);
        saveStats();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        setupScoreboard(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        addDeath(victim);

        Player killer = victim.getKiller();
        if (killer != null && !killer.equals(victim)) {
            addKill(killer);
        }
    }

    public void setupScoreboard(Player player) {
        if (disabledScoreboards.contains(player.getUniqueId())) return;
        ScoreboardManager sm = Bukkit.getScoreboardManager();
        if (sm == null) return;

        Scoreboard board = sm.getNewScoreboard();
        Objective objective = board.registerNewObjective("axoScore", Criteria.DUMMY, "§x§5§B§F§5§D§0a§x§5§3§E§1§D§3x§x§4§B§C§E§D§6o §x§3§C§A§7§D§Bc§x§3§4§9§3§D§Eʀ§x§2§C§7§F§E§1a§x§2§4§6§C§E§3ꜰ§x§1§C§5§8§E§6ᴛ");
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        player.setScoreboard(board);
    }

    public void updateScoreboards() {
        animationFrame++;
        Plugin trapPlugin = Bukkit.getPluginManager().getPlugin("AxoTrap");
        if (trapPlugin == null) {
            trapPlugin = Bukkit.getPluginManager().getPlugin("TrapPlugin");
        }
        Plugin luckPermsPlugin = Bukkit.getPluginManager().getPlugin("LuckPerms");

        String[] titles = {
            "§x§5§B§F§5§D§0A§x§4§B§C§E§D§6X§x§3§C§A§7§D§BO §x§2§C§7§F§E§1C§x§1§C§5§8§E§6R§x§2§4§6§C§E§3A§x§3§4§9§3§D§EF§x§5§3§E§1§D§3T",
            "§x§3§C§A§7§D§B◇ §x§5§B§F§5§D§0AXO §x§2§C§7§F§E§1CRAFT §x§3§C§A§7§D§B◇",
            "§x§1§C§5§8§E§6◆ §x§2§4§6§C§E§3AXO CRAFT §x§1§C§5§8§E§6◆"
        };
        String currentTitle = titles[animationFrame % titles.length];

        ZonedDateTime trTime = ZonedDateTime.now(ZoneId.of("Europe/Istanbul"));
        String dateStr = trTime.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"));

        int onlinePlayers = Bukkit.getOnlinePlayers().size();

        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();
            if (disabledScoreboards.contains(uuid)) continue;

            Scoreboard board = player.getScoreboard();
            if (board == null || board.getObjective("axoScore") == null) {
                setupScoreboard(player);
                board = player.getScoreboard();
            }

            Objective objective = board.getObjective("axoScore");
            if (objective == null) continue;

            objective.setDisplayName(currentTitle);

            int kills = getKills(player);
            int deaths = getDeaths(player);

            String moneyStr = "0";
            if (economy != null) {
                try {
                    double balance = economy.getBalance(player);
                    moneyStr = formatMoney(balance);
                } catch (Exception ignored) {}
            }

            String coloredNameAndTag = ChatColor.WHITE + player.getName();
            if (luckPermsPlugin != null && luckPermsPlugin.isEnabled()) {
                try {
                    Object lpProvider = net.luckperms.api.LuckPermsProvider.get();
                    Method getUserManagerMethod = lpProvider.getClass().getMethod("getUserManager");
                    Object userManager = getUserManagerMethod.invoke(lpProvider);
                    Method getUserMethod = userManager.getClass().getMethod("getUser", java.util.UUID.class);
                    Object user = getUserMethod.invoke(userManager, uuid);

                    if (user != null) {
                        Method getCachedDataMethod = user.getClass().getMethod("getCachedData");
                        Object cachedData = getCachedDataMethod.invoke(user);
                        Method getMetaDataMethod = cachedData.getClass().getMethod("getMetaData");
                        Object metaData = getMetaDataMethod.invoke(cachedData);
                        Method getPrefixMethod = metaData.getClass().getMethod("getPrefix");
                        Object prefixObj = getPrefixMethod.invoke(metaData);

                        String prefix = (prefixObj != null) ? ChatColor.translateAlternateColorCodes('&', prefixObj.toString()) : "";
                        coloredNameAndTag = prefix + " " + ChatColor.RESET + player.getName();
                    }
                } catch (Exception ignored) {}
            } else {
                coloredNameAndTag = ChatColor.GREEN + player.getName();
            }

            // Trap Bilgileri
            String trapOwner = "yok";
            String trapName = "-";
            String trapHealth = "-";
            String trapId = "-";

            if (trapPlugin instanceof JavaPlugin && trapPlugin.isEnabled()) {
                try {
                    FileConfiguration trapConfig = ((JavaPlugin) trapPlugin).getConfig();
                    Location loc = player.getLocation();
                    String chunkKey = loc.getWorld().getName() + ";" 
                            + loc.getChunk().getX() + ";" + loc.getChunk().getZ();
                    String trapKey = chunkKey;

                    String parentKey = trapConfig.getString("traps." + chunkKey + ".parent");
                    if (parentKey != null && !parentKey.isEmpty()) {
                        trapKey = parentKey;
                    }

                    String path = "traps." + trapKey;
                    if (trapConfig.contains(path)) {
                        trapName = trapConfig.getString(path + ".name", "Trap");
                        trapHealth = String.valueOf(trapConfig.getInt(path + ".health", 0));
                        trapId = String.valueOf(trapConfig.getInt(path + ".id", 0));

                        String ownerUuid = trapConfig.getString(path + ".owner", "NONE");
                        trapOwner = trapConfig.getString(path + ".owner-name",
                                "NONE".equalsIgnoreCase(ownerUuid) ? "yok" : ownerUuid);
                    }
                } catch (Exception ignored) {}
            }

            // İstediğin yazı stilleri, simgeler ve düzen korunmuştur
            java.util.List<String> lineList = new java.util.ArrayList<>();
            lineList.add(ChatColor.GRAY + dateStr);
            lineList.add(ChatColor.WHITE + "");
            lineList.add("§a✏️ ꜱᴇɴ: " + coloredNameAndTag);
            lineList.add("§e💰 ᴘᴀʀᴀ: " + ChatColor.GREEN + moneyStr);
            lineList.add("§c⚔ Öʟᴅüʀᴍᴇ: " + ChatColor.GREEN + kills);
            lineList.add("§c💀 Öʟᴍᴇ: " + ChatColor.RED + deaths);
            lineList.add(ChatColor.WHITE + " ");
            lineList.add("§7-------Trap Bilgileri------");
            lineList.add("§b⚑ Trap Adı: " + ChatColor.WHITE + trapName);
            lineList.add("§b❤ ᴛʀᴀᴘ ᴄᴀɴı: " + ChatColor.WHITE + trapHealth);
            lineList.add("§b🆔 ᴛʀᴀᴘ ıᴅ: " + ChatColor.WHITE + trapId);
            lineList.add("§b👑 ᴛʀᴀᴘ ꜱᴀʜɪʙɪ: " + ChatColor.WHITE + trapOwner);
            lineList.add(ChatColor.WHITE + "  ");
            lineList.add("§a🖥 ꜱᴜɴᴜᴄᴜ: " + ChatColor.GREEN + "trappvp");
            lineList.add("§9👥 Çᴇᴠʀɪᴍ ɪçɪ: " + ChatColor.WHITE + onlinePlayers);
            lineList.add(ChatColor.WHITE + "   ");
            lineList.add("§eᴀxᴏᴄʀᴀꜰᴛ.ᴍᴄꜱʜ.ɪᴏ");

            String[] newLines = lineList.toArray(new String[0]);

            renderLines(board, objective, newLines);

            lastLines.put(uuid, newLines);
        }
    }
}
