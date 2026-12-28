package com.example.murdermystery;

import com.example.murdermystery.MurderMystery.GameState;
import com.example.murdermystery.MurderMystery.Role;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

public class GameListener implements Listener {

    private final MurderMystery plugin;

    public GameListener(MurderMystery plugin) {
        this.plugin = plugin;
    }

    // 取消环境伤害（摔落、火焰等）
    @EventHandler
    public void onAnyDamage(EntityDamageEvent event) {
        if (plugin.getState() != GameState.INGAME) return;
        if (event instanceof EntityDamageByEntityEvent) return;
        if (event.getEntity() instanceof Player) {
            event.setCancelled(true);
        }
    }

    // 近战砍杀 & 弓箭判定
    @EventHandler
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (plugin.getState() != GameState.INGAME) return;
        if (!(event.getEntity() instanceof Player victim)) return;

        event.setCancelled(true);
        if (plugin.getRole(victim) == Role.SPECTATOR) return;

        if (event.getDamager() instanceof Player attacker) {
            if (plugin.getRole(attacker) == Role.MURDERER &&
                    attacker.getInventory().getItemInMainHand().getType() == Material.IRON_SWORD) {
                killPlayer(victim, attacker);
            }
        } else if (event.getDamager() instanceof Arrow arrow && arrow.getShooter() instanceof Player shooter) {
            arrow.remove();
            if (victim.equals(shooter)) return;

            if (plugin.getRole(victim) == Role.MURDERER) {
                killPlayer(victim, shooter);
                Bukkit.broadcastMessage("§a" + shooter.getName() + " 射杀了杀手！");
            } else {
                killPlayer(victim, shooter);
                killPlayer(shooter, null);
                Bukkit.broadcastMessage("§c" + shooter.getName() + " 误杀了无辜的平民！");
            }
        }
    }

    // 禁止捡回射出去的箭 & 处理侦探 5 秒自动填装
    @EventHandler
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (plugin.getState() != GameState.INGAME) return;
        if (!(event.getEntity() instanceof Arrow arrow)) return;

        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        if (arrow.getShooter() instanceof Player shooter && plugin.getRole(shooter) == Role.DETECTIVE) {
            plugin.scheduleBowRecharge(shooter);
        }
    }

    // 杀手右键投掷飞刀（带 5 秒冷却）
    @EventHandler
    public void onThrowKnife(PlayerInteractEvent event) {
        if (plugin.getState() != GameState.INGAME) return;
        if (event.getHand() != EquipmentSlot.HAND) return;

        Player p = event.getPlayer();
        if (plugin.getRole(p) != Role.MURDERER) return;
        if (event.getItem() == null || event.getItem().getType() != Material.IRON_SWORD) return;
        if (!event.getAction().name().contains("RIGHT_CLICK")) return;

        event.setCancelled(true);
        if (p.hasCooldown(Material.IRON_SWORD)) {
            return;
        }
        p.setCooldown(Material.IRON_SWORD, 100); // 5 秒冷却
        p.playSound(p.getLocation(), Sound.ENTITY_TRIDENT_THROW, 0.9f, 1.4f);

        Location spawnLoc = p.getEyeLocation().clone().add(0, -0.7, 0);
        Vector direction = p.getEyeLocation().getDirection().normalize().multiply(1.25);

        ArmorStand knifeStand = p.getWorld().spawn(spawnLoc, ArmorStand.class, stand -> {
            stand.setInvisible(true);
            stand.setGravity(false);
            stand.setBasePlate(false);
            stand.setSmall(true);
            stand.setRightArmPose(new EulerAngle(Math.toRadians(90), 0, 0));
            stand.getEquipment().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        });
        plugin.trackEntity(knifeStand);

        BukkitTask task = new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                ticks++;
                if (plugin.getState() != GameState.INGAME || ticks > 40 || knifeStand.isDead()
                        || knifeStand.getLocation().add(0, 0.5, 0).getBlock().getType().isSolid()) {
                    knifeStand.remove();
                    cancel();
                    return;
                }
                knifeStand.teleport(knifeStand.getLocation().add(direction));

                for (Entity nearby : knifeStand.getNearbyEntities(0.8, 1.0, 0.8)) {
                    if (nearby instanceof Player target && !target.equals(p) && plugin.getRole(target) != Role.SPECTATOR) {
                        killPlayer(target, p);
                        knifeStand.remove();
                        cancel();
                        return;
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
        plugin.trackTask(task);
    }

    // 捡取金锭 & 捡取侦探掉落的弓
    @EventHandler
    public void onPickup(EntityPickupItemEvent event) {
        if (plugin.getState() != GameState.INGAME) return;
        if (!(event.getEntity() instanceof Player p)) return;

        Role role = plugin.getRole(p);
        ItemStack stack = event.getItem().getItemStack();

        // 捡取侦探掉落的弓
        if (stack.getType() == Material.BOW) {
            event.setCancelled(true);
            if (role == Role.INNOCENT) {
                event.getItem().remove();
                plugin.promoteToDetective(p);
            }
            return;
        }

        // 屏蔽箭矢拾取
        if (stack.getType() == Material.ARROW) {
            event.setCancelled(true);
            return;
        }

        // 拾取金锭（直接接管入包逻辑，确保数量和快捷栏显示零误差）
        if (stack.getType() == Material.GOLD_INGOT) {
            event.setCancelled(true);
            if (role == Role.MURDERER || role == Role.SPECTATOR) return;

            int gained = stack.getAmount();
            event.getItem().remove();
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);

            int total = plugin.getGoldCount().getOrDefault(p.getUniqueId(), 0) + gained;
            if (role == Role.INNOCENT && total >= 10) {
                total -= 10;
                plugin.giveInnocentBow(p);
                p.sendMessage("§a收集满 10 个金锭，你获得了一把防身之弓和一支箭！");
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
            }

            plugin.getGoldCount().put(p.getUniqueId(), total);
            if (total > 0) {
                p.getInventory().setItem(8, new ItemStack(Material.GOLD_INGOT, Math.min(total, 64)));
            } else {
                p.getInventory().setItem(8, null);
            }
            plugin.updateScoreboard(p);
        }
    }

    // 禁止游戏内丢弃物品（避免按到 Q 把剑或弓扔掉）
    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (plugin.getState() == GameState.INGAME) {
            event.setCancelled(true);
        }
    }

    // 玩家掉线处理
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (plugin.getState() != GameState.INGAME) return;
        Player p = event.getPlayer();
        Role role = plugin.getRole(p);
        if (role == Role.SPECTATOR) return;

        plugin.setRole(p, Role.SPECTATOR);
        if (role == Role.DETECTIVE) {
            Bukkit.broadcastMessage("§e侦探已掉线！侦探之弓掉落在原地！");
            plugin.dropDetectiveBow(p.getLocation());
        }
        plugin.updateAllScoreboards();
        plugin.checkWinCondition();
    }

    private void killPlayer(Player victim, Player killer) {
        Role oldRole = plugin.getRole(victim);
        if (oldRole == Role.SPECTATOR) return;

        plugin.setRole(victim, Role.SPECTATOR);
        victim.setGameMode(GameMode.SPECTATOR);
        victim.getInventory().clear();
        victim.playSound(victim.getLocation(), Sound.ENTITY_PLAYER_DEATH, 1f, 1f);
        victim.sendTitle("§c你死了！", "§7你现在是旁观者", 10, 50, 10);

        if (oldRole == Role.DETECTIVE) {
            Bukkit.broadcastMessage("§e侦探已阵亡！侦探之弓已掉落，平民可以前去捡取！");
            plugin.dropDetectiveBow(victim.getLocation());
        }

        plugin.updateAllScoreboards();
        plugin.checkWinCondition();
    }
}
