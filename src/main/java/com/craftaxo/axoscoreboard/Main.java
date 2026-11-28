package com.craftaxo.axoscoreboard;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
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
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class Main extends JavaPlugin implements Listener {

    private File statsFile;
    private FileConfiguration statsConfig;
    private static Economy economy = null;
    
    private final Map<UUID, String[]> lastLines = new HashMap<>();
    private int animationFrame = 0;

    @Override
    public void onEnable() {
        createStatsFile();
        getServer().getPluginManager().registerEvents(this, this);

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

    private String readTrapValue(Object trap, String... methodNames) {
        for (String methodName : methodNames) {
            try {
                Object value = trap.getClass().getMethod(methodName).invoke(trap);
                if (value != null) return value.toString();
            } catch (Exception ignored) {}
        }
        return "-";
    }

    private int safeSplitIndex(String value, int requested) {
        int cut = Math.min(requested, value.length());
        // Never split a legacy formatting pair.
        if (cut > 0 && value.charAt(cut - 1) == '§') cut--;

        // Keep a complete 1.16+ hex color sequence (§x§R§R§G§G§B§B) together.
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
        // Paper 1.21 scoreboard team prefix/suffix support longer text than the
        // old 16-character limit. Keep each part below the protocol-safe limit.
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
        for (String oldEntry : board.getEntries()) {
            board.resetScores(oldEntry);
        }
        for (Team oldTeam : new java.util.ArrayList<>(board.getTeams())) {
            if (oldTeam.getName().startsWith("axoLine")) {
                oldTeam.unregister();
            }
        }

        ChatColor[] uniqueCodes = ChatColor.values();
        if (lines.length > uniqueCodes.length) {
            getLogger().warning("Scoreboard satir sayisi benzersiz satir kapasitesini asti: " + lines.length);
        }

        for (int i = 0; i < lines.length; i++) {
            String[] parts = splitLine(lines[i]);
            // A color control code is an invisible, unique scoreboard entry.
            String entry = uniqueCodes[i % uniqueCodes.length].toString();

            Team team = board.registerNewTeam("axoLine" + i);
            team.setPrefix(parts[0]);
            team.setSuffix(parts[2]);
            team.addEntry(entry);
            objective.getScore(entry).setScore(lines.length - i);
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
        ScoreboardManager sm = Bukkit.getScoreboardManager();
        if (sm == null) return;

        Scoreboard board = sm.getNewScoreboard();
        Objective objective = board.registerNewObjective("axoScore", Criteria.DUMMY, "§x§5§B§F§5§D§0a§x§5§3§E§1§D§3x§x§4§B§C§E§D§6o §x§3§C§A§7§D§Bc§x§3§4§9§3§D§Eʀ§x§2§C§7§F§E§1a§x§2§4§6§C§E§3ꜰ§x§1§C§5§8§E§6ᴛ");
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        player.setScoreboard(board);
    }

    public void updateScoreboards() {
        animationFrame++;
        Plugin trapPlugin = Bukkit.getPluginManager().getPlugin("TrapPlugin");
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
                    Object user = getUserMethod.invoke(userManager, player.getUniqueId());

                    if (user != null) {
                        Method getCachedDataMethod = user.getClass().getMethod("getCachedData");
                        Object cachedData = getCachedDataMethod.invoke(user);
                        Method getMetaDataMethod = cachedData.getClass().getMethod("getMetaData");
                        Object metaData = getMetaDataMethod.invoke(cachedData);
                        Method getPrefixMethod = metaData.getClass().getMethod("getPrefix");
                        Object prefixObj = getPrefixMethod.invoke(metaData);

                        String prefix = (prefixObj != null) ? ChatColor.translateAlternateColorCodes('&', prefixObj.toString()) : "";
                        coloredNameAndTag = prefix + " " + player.getName();
                    }
                } catch (Exception ignored) {}
            } else {
                coloredNameAndTag = ChatColor.GREEN + player.getName();
            }

            // Trap Değişkenleri
            String trapOwner = "yok";
            String trapName = "-";
            String trapHealth = "-";
            String trapId = "-";
            boolean hasActiveTrap = false;

            if (trapPlugin != null && trapPlugin.isEnabled()) {
                try {
                    Object trapInstance = null;

                    // 1. Oyuncunun bulunduğu chunk veya lokasyon üzerindeki trapi bul
                    Location loc = player.getLocation();
                    Chunk chunk = loc.getChunk();
                    String[] locMethodNames = {"getTrapByLocation", "getTrapAt", "getTrapByChunk", "getTrap"};
                    for (String mName : locMethodNames) {
                        try {
                            Method m = trapPlugin.getClass().getMethod(mName, Location.class);
                            trapInstance = m.invoke(trapPlugin, loc);
                            if (trapInstance != null) break;
                        } catch (Exception e1) {
                            try {
                                Method m = trapPlugin.getClass().getMethod(mName, Chunk.class);
                                trapInstance = m.invoke(trapPlugin, chunk);
                                if (trapInstance != null) break;
                            } catch (Exception ignored) {}
                        }
                    }

                    // 2. Bulunmadıysa kayıtlı tüm trapleri tarayarak sahip veya üye olduğu trapi yakala
                    if (trapInstance == null) {
                        String[] listMethodNames = {"getTraps", "getAllTraps", "getRegisteredTrabs", "getPluginTraps"};
                        for (String mName : listMethodNames) {
                            try {
                                Method m = trapPlugin.getClass().getMethod(mName);
                                Object result = m.invoke(trapPlugin);
                                if (result instanceof Collection) {
                                    for (Object t : (Collection<?>) result) {
                                        try {
                                            Method ownerM = t.getClass().getMethod("getOwner");
                                            Object ownerObj = ownerM.invoke(t);
                                            if (ownerObj != null && (ownerObj.toString().equalsIgnoreCase(player.getName()) || ownerObj.equals(player.getUniqueId()))) {
                                                trapInstance = t;
                                                break;
                                            }
                                        } catch (Exception ignored) {}

                                        try {
                                            Method membersM = t.getClass().getMethod("getMembers");
                                            Object membersObj = membersM.invoke(t);
                                            if (membersObj instanceof Collection && ((Collection<?>) membersObj).contains(player.getName())) {
                                                trapInstance = t;
                                                break;
                                            }
                                        } catch (Exception ignored) {}
                                    }
                                }
                                if (trapInstance != null) break;
                            } catch (Exception ignored) {}
                        }
                    }

                    if (trapInstance != null) {
                        hasActiveTag: { hasActiveTrap = true; }

                        trapName = readTrapValue(trapInstance, "getName", "getTrapName", "getDisplayName", "getTitle");

                        String[] ownerMethods = {"getOwnerName", "getOwner", "getOwnerString"};
                        for (String om : ownerMethods) {
                            try {
                                Method m = trapInstance.getClass().getMethod(om);
                                Object val = m.invoke(trapInstance);
                                if (val != null) {
                                    trapOwner = val.toString();
                                    break;
                                }
                            } catch (Exception ignored) {}
                        }

                        String[] healthMethods = {"getHealth", "getCurrentHealth", "getHp", "getMaxHealth"};
                        for (String hm : healthMethods) {
                            try {
                                Method m = trapInstance.getClass().getMethod(hm);
                                Object val = m.invoke(trapInstance);
                                if (val != null) {
                                    trapHealth = val.toString();
                                    break;
                                }
                            } catch (Exception ignored) {}
                        }

                        String[] idMethods = {"getId", "getTrapId", "getNumber", "getIdentifier"};
                        for (String im : idMethods) {
                            try {
                                Method m = trapInstance.getClass().getMethod(im);
                                Object val = m.invoke(trapInstance);
                                if (val != null) {
                                    trapId = val.toString();
                                    break;
                                }
                            } catch (Exception ignored) {}
                        }
                    }
                } catch (Exception ignored) {}
            }

            // Satırları dinamik oluşturma (Trap alanındaysa gösterir, çıkınca gizler)
            java.util.List<String> lineList = new java.util.ArrayList<>();
            lineList.add(ChatColor.GRAY + dateStr);
            lineList.add(ChatColor.WHITE + "");
            lineList.add("✏️ ꜱᴇɴ: " + coloredNameAndTag);
            lineList.add("💰 ᴘᴀʀᴀ: " + ChatColor.GREEN + moneyStr);
            lineList.add("⚔ Öʟᴅüʀᴍᴇ: " + ChatColor.GREEN + kills);
            lineList.add("💀 Öʟᴍᴇ: " + ChatColor.RED + deaths);
            
            if (hasActiveTrap) {
                lineList.add(ChatColor.WHITE + " ");
                lineList.add(ChatColor.WHITE + "⚑ ᴛʀᴀᴘ ᴀᴅı: " + ChatColor.BLUE + trapName);
                lineList.add(ChatColor.WHITE + "❤ ᴛʀᴀᴘ ᴄᴀɴı: " + ChatColor.BLUE + trapHealth);
                lineList.add(ChatColor.WHITE + "🆔 ᴛʀᴀᴘ ıᴅ: " + ChatColor.BLUE + trapId);
                lineList.add(ChatColor.WHITE + "👑 ᴛʀᴀᴘ ꜱᴀʜɪʙɪ: " + ChatColor.BLUE + trapOwner);
            }

            lineList.add(ChatColor.WHITE + "  ");
            lineList.add(ChatColor.WHITE + "🖥 ꜱᴜɴᴜᴄᴜ: " + ChatColor.GREEN + "trappvp");
            lineList.add(ChatColor.WHITE + "🟢 Çᴇᴠʀɪᴍ ɪçɪ: " + ChatColor.BLUE + onlinePlayers);
            lineList.add(ChatColor.WHITE + "   ");
            lineList.add(ChatColor.BLUE + "ᴀxᴏᴄʀᴀꜰᴛ.ᴍᴄꜱʜ.ɪᴏ");

            String[] newLines = lineList.toArray(new String[0]);

            renderLines(board, objective, newLines);

            lastLines.put(player.getUniqueId(), newLines);
        }
    }
}
