package com.example.murdermystery;

import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.*;

import java.util.*;

public class MurderMystery extends JavaPlugin {

    public enum Role {
        INNOCENT("§a平民"),
        DETECTIVE("§b侦探"),
        MURDERER("§c杀手"),
        SPECTATOR("§7旁观者");

        private final String displayName;
        Role(String displayName) { this.displayName = displayName; }
        public String getDisplayName() { return displayName; }
    }

    public enum GameState { WAITING, INGAME, ENDING }

    private GameState state = GameState.WAITING;
    private final Map<UUID, Role> playerRoles = new HashMap<>();
    private final Map<UUID, Integer> goldCount = new HashMap<>();
    private final List<Location> goldSpawners = new ArrayList<>();
    private final List<Entity> spawnedEntities = new ArrayList<>();
    private final List<BukkitTask> activeTasks = new ArrayList<>();

    private int timeLeft = 270; // 4分30秒

    @Override
    public void onEnable() {
        loadGoldSpawners();
        getServer().getPluginManager().registerEvents(new GameListener(this), this);
        getLogger().info("密室杀手 v2.0 插件已加载！已载入 " + goldSpawners.size() + " 个金锭刷新点。");
    }

    @Override
    public void onDisable() {
        cancelAllTasks();
        cleanupEntities();
        resetAllScoreboards();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase("mm")) return false;
        if (!sender.isOp() && !sender.hasPermission("mm.admin")) {
            sender.sendMessage("§c你没有权限使用此指令！");
            return true;
        }
        if (args.length == 0) {
            sender.sendMessage("§e用法: /mm <start | stop | addgold | cleargold>");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "start" -> startGame();
            case "stop" -> {
                if (state == GameState.INGAME) {
                    endGame("§e管理员强制结束了本局游戏。");
                } else {
                    sender.sendMessage("§c当前没有正在进行的游戏。");
                }
            }
            case "addgold" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("§c请在游戏内使用此指令！");
                    return true;
                }
                Location loc = p.getLocation();
                goldSpawners.add(loc);
                saveGoldSpawners();
                p.sendMessage("§a已添加第 " + goldSpawners.size() + " 个金锭刷新点！");
            }
            case "cleargold" -> {
                goldSpawners.clear();
                saveGoldSpawners();
                sender.sendMessage("§a已清空所有金锭刷新点。");
            }
            default -> sender.sendMessage("§e用法: /mm <start | stop | addgold | cleargold>");
        }
        return true;
    }

    public void startGame() {
        if (state == GameState.INGAME) {
            Bukkit.broadcastMessage("§c游戏已经在进行中了！");
            return;
        }
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        if (players.size() < 2) {
            Bukkit.broadcastMessage("§c人数不足，至少需要 2 名玩家！");
            return;
        }

        state = GameState.INGAME;
        playerRoles.clear();
        goldCount.clear();
        cleanupEntities();
        cancelAllTasks();
        timeLeft = 270;

        Collections.shuffle(players);
        Player murderer = players.get(0);
        Player detective = players.get(1);

        for (Player p : players) {
            p.getInventory().clear();
            p.setGameMode(GameMode.ADVENTURE);
            p.setHealth(20.0);
            p.setFoodLevel(20);
            p.setCooldown(Material.IRON_SWORD, 0);
            p.setCooldown(Material.BOW, 0);
            goldCount.put(p.getUniqueId(), 0);

            if (p.equals(murderer)) {
                playerRoles.put(p.getUniqueId(), Role.MURDERER);
                p.sendTitle("§c§l你是杀手！", "§e15 秒后获得武器，消灭所有人", 10, 70, 20);
                p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.6f, 1.2f);
                scheduleKnifeDelivery(p);
            } else if (p.equals(detective)) {
                playerRoles.put(p.getUniqueId(), Role.DETECTIVE);
                p.sendTitle("§b§l你是侦探！", "§e找出并射杀隐藏的杀手", 10, 70, 20);
                giveBowAndArrow(p, "§b侦探之弓");
            } else {
                playerRoles.put(p.getUniqueId(), Role.INNOCENT);
                p.sendTitle("§a§l你是平民！", "§e躲避杀手，收集 10 个金锭兑换弓箭", 10, 70, 20);
            }
            updateScoreboard(p);
        }

        startGameLoop();
        startGoldSpawnerLoop();
    }

    // 开局延迟 15 秒给杀手发刀
    private void scheduleKnifeDelivery(Player murderer) {
        BukkitTask task = new BukkitRunnable() {
            int countdown = 15;

            @Override
            public void run() {
                if (state != GameState.INGAME || !murderer.isOnline() || getRole(murderer) != Role.MURDERER) {
                    cancel();
                    return;
                }
                if (countdown <= 0) {
                    ItemStack knife = new ItemStack(Material.IRON_SWORD);
                    ItemMeta meta = knife.getItemMeta();
                    if (meta != null) {
                        meta.setDisplayName("§c杀手之刃");
                        meta.setLore(Arrays.asList("§7左键近战一击必杀", "§7右键投掷飞刀（5秒冷却）"));
                        meta.setUnbreakable(true);
                        knife.setItemMeta(meta);
                    }
                    // 放在快捷栏第 2 格（索引 1），避免开局空手误触暴露
                    murderer.getInventory().setItem(1, knife);
                    murderer.playSound(murderer.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 1f, 1f);
                    murderer.sendMessage("§c你已获得杀手之刃！行动吧！");
                    cancel();
                    return;
                }
                if (countdown == 15 || countdown <= 5) {
                    murderer.sendMessage("§e武器将在 §c" + countdown + " §e秒后发放...");
                }
                countdown--;
            }
        }.runTaskTimer(this, 0L, 20L);
        activeTasks.add(task);
    }

    public void giveBowAndArrow(Player p, String bowName) {
        ItemStack bow = new ItemStack(Material.BOW);
        ItemMeta meta = bow.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(bowName);
            meta.setUnbreakable(true);
            bow.setItemMeta(meta);
        }
        p.getInventory().setItem(1, bow);
        p.getInventory().addItem(new ItemStack(Material.ARROW, 1));
    }

    public void giveInnocentBow(Player p) {
        boolean hasBow = p.getInventory().contains(Material.BOW);
        if (hasBow) {
            p.getInventory().addItem(new ItemStack(Material.ARROW, 1));
        } else {
            giveBowAndArrow(p, "§a防身之弓");
        }
    }

    public void promoteToDetective(Player p) {
        playerRoles.put(p.getUniqueId(), Role.DETECTIVE);
        if (!p.getInventory().contains(Material.BOW)) {
            giveBowAndArrow(p, "§b侦探之弓");
        } else {
            p.getInventory().addItem(new ItemStack(Material.ARROW, 1));
        }
        p.sendTitle("§b§l你成了新侦探！", "§e使用弓箭击败杀手", 10, 50, 10);
        Bukkit.broadcastMessage("§e一名平民捡起了侦探之弓，成为了新的侦探！");
        updateAllScoreboards();
    }

    public void dropDetectiveBow(Location loc) {
        if (loc.getWorld() == null) return;
        ItemStack bow = new ItemStack(Material.BOW);
        ItemMeta meta = bow.getItemMeta();
        if (meta != null) {
            meta.setDisplayName("§b侦探之弓");
            meta.setUnbreakable(true);
            bow.setItemMeta(meta);
        }
        Item dropped = loc.getWorld().dropItemNaturally(loc, bow);
        dropped.setCustomName("§b§l侦探之弓");
        dropped.setCustomNameVisible(true);
        trackEntity(dropped);
    }

    // 侦探射击后 5 秒自动填装箭矢
    public void scheduleBowRecharge(Player detective) {
        detective.setCooldown(Material.BOW, 100);
        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                if (state != GameState.INGAME || !detective.isOnline() || getRole(detective) != Role.DETECTIVE) {
                    return;
                }
                if (!detective.getInventory().contains(Material.ARROW)) {
                    detective.getInventory().setItem(9, new ItemStack(Material.ARROW, 1));
                    detective.playSound(detective.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.8f, 1.5f);
                }
            }
        }.runTaskLater(this, 100L);
        activeTasks.add(task);
    }

    // 主循环：倒计时与刷新计分板
    private void startGameLoop() {
        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                if (state != GameState.INGAME) {
                    cancel();
                    return;
                }
                timeLeft--;
                updateAllScoreboards();
                if (timeLeft <= 0) {
                    endGame("§c时间到！杀手获得了胜利！");
                    cancel();
                }
            }
        }.runTaskTimer(this, 20L, 20L);
        activeTasks.add(task);
    }

    // 每 6 秒在随机刷新点生成 1 个金锭
    private void startGoldSpawnerLoop() {
        if (goldSpawners.isEmpty()) return;
        Random random = new Random();
        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                if (state != GameState.INGAME) {
                    cancel();
                    return;
                }
                Location loc = goldSpawners.get(random.nextInt(goldSpawners.size()));
                if (loc.getWorld() == null) return;

                // 避免同一个点位金锭无限堆叠
                boolean alreadyHasGold = loc.getWorld().getNearbyEntities(loc, 1.2, 1.2, 1.2).stream()
                        .anyMatch(e -> e instanceof Item item && item.getItemStack().getType() == Material.GOLD_INGOT);
                if (!alreadyHasGold) {
                    Item gold = loc.getWorld().dropItem(loc.clone().add(0, 0.3, 0), new ItemStack(Material.GOLD_INGOT, 1));
                    gold.setVelocity(gold.getVelocity().zero());
                    trackEntity(gold);
                }
            }
        }.runTaskTimer(this, 60L, 120L);
        activeTasks.add(task);
    }

    public void updateAllScoreboards() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            updateScoreboard(p);
        }
    }

    public void updateScoreboard(Player p) {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) return;

        Scoreboard board = manager.getNewScoreboard();
        Objective obj = board.registerNewObjective("mm_board", Criteria.DUMMY, "§e§l密室杀手");
        obj.setDisplaySlot(DisplaySlot.SIDEBAR);

        Role role = getRole(p);
        int innocentAlive = countAliveInnocents();
        int gold = goldCount.getOrDefault(p.getUniqueId(), 0);
        String timeStr = String.format("%02d:%02d", timeLeft / 60, timeLeft % 60);

        // 从下往上的分数越大越靠上
        obj.getScore("§1").setScore(8);
        obj.getScore("§f身份: " + role.getDisplayName()).setScore(7);
        obj.getScore("§2").setScore(6);
        obj.getScore("§f剩余好人: §a" + innocentAlive).setScore(5);
        obj.getScore("§f你的金锭: §6" + gold + " §7/ 10").setScore(4);
        obj.getScore("§3").setScore(3);
        obj.getScore("§f剩余时间: §e" + timeStr).setScore(2);
        obj.getScore("§4").setScore(1);

        p.setScoreboard(board);
    }

    private void resetAllScoreboards() {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) return;
        Scoreboard main = manager.getMainScoreboard();
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.setScoreboard(main);
        }
    }

    private int countAliveInnocents() {
        int count = 0;
        for (Role r : playerRoles.values()) {
            if (r == Role.INNOCENT || r == Role.DETECTIVE) count++;
        }
        return count;
    }

    public void checkWinCondition() {
        if (state != GameState.INGAME) return;

        boolean murdererAlive = playerRoles.containsValue(Role.MURDERER);
        int innocentsAlive = countAliveInnocents();

        if (!murdererAlive) {
            endGame("§a杀手已被击败！好人阵营获胜！");
        } else if (innocentsAlive == 0) {
            endGame("§c所有平民和侦探已阵亡！杀手获胜！");
        }
    }

    public void endGame(String message) {
        state = GameState.ENDING;
        cancelAllTasks();
        cleanupEntities();
        resetAllScoreboards();

        Bukkit.broadcastMessage("§e==============================");
        Bukkit.broadcastMessage(message);
        Bukkit.broadcastMessage("§e==============================");

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.setGameMode(GameMode.SURVIVAL);
            p.getInventory().clear();
            p.setCooldown(Material.IRON_SWORD, 0);
            p.setCooldown(Material.BOW, 0);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
        }

        playerRoles.clear();
        goldCount.clear();
        state = GameState.WAITING;
    }

    public void trackEntity(Entity entity) {
        spawnedEntities.add(entity);
    }

    public void trackTask(BukkitTask task) {
        activeTasks.add(task);
    }

    private void cleanupEntities() {
        for (Entity e : spawnedEntities) {
            if (e != null && !e.isDead()) {
                e.remove();
            }
        }
        spawnedEntities.clear();
    }

    private void cancelAllTasks() {
        for (BukkitTask task : activeTasks) {
            if (task != null && !task.isCancelled()) {
                task.cancel();
            }
        }
        activeTasks.clear();
    }

    private void saveGoldSpawners() {
        List<String> serialized = new ArrayList<>();
        for (Location loc : goldSpawners) {
            if (loc.getWorld() == null) continue;
            serialized.add(String.format(Locale.US, "%s,%.2f,%.2f,%.2f",
                    loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ()));
        }
        getConfig().set("gold-spawners", serialized);
        saveConfig();
    }

    private void loadGoldSpawners() {
        goldSpawners.clear();
        for (String str : getConfig().getStringList("gold-spawners")) {
            String[] parts = str.split(",");
            if (parts.length != 4) continue;
            World world = Bukkit.getWorld(parts[0]);
            if (world == null) continue;
            try {
                goldSpawners.add(new Location(world,
                        Double.parseDouble(parts[1]),
                        Double.parseDouble(parts[2]),
                        Double.parseDouble(parts[3])));
            } catch (NumberFormatException ignored) {}
        }
    }

    public GameState getState() { return state; }
    public Role getRole(Player p) { return playerRoles.getOrDefault(p.getUniqueId(), Role.SPECTATOR); }
    public void setRole(Player p, Role role) { playerRoles.put(p.getUniqueId(), role); }
    public Map<UUID, Integer> getGoldCount() { return goldCount; }
}
