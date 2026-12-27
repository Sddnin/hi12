package com.qusin.gambler;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

final class CombatListener implements Listener {
    private static final class State {
        int win, lose;
        String last;
        long time, thornsUntil, disarmedUntil, noFallUntil;
        double thorns;
    }

    private final GamblerBook plugin;
    private final Items items;
    private final Map<UUID, State> states = new HashMap<>();
    private final Map<UUID, Float> charge = new HashMap<>();

    CombatListener(GamblerBook plugin, Items items) {
        this.plugin = plugin;
        this.items = items;
    }

    private State state(Entity e) { return states.computeIfAbsent(e.getUniqueId(), k -> new State()); }

    private void later(Runnable r) { plugin.getServer().getScheduler().runTask(plugin, r); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
        charge.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onPreAttack(PrePlayerAttackEntityEvent e) {
        charge.put(e.getPlayer().getUniqueId(), e.getPlayer().getAttackCooldown());
    }

    @EventHandler(ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player) || !(e.getProjectile() instanceof AbstractArrow a)) return;
        // Phải kéo căng cung mới tính con bạc, tránh spam
        if (Items.has(e.getBow(), items.gambler) && e.getForce() >= 0.9f) Items.tag(a, items.gambler);
        if (Items.has(e.getBow(), items.boom)) Items.tag(a, items.boom);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Firework f && Items.has(f, items.gambler)) {
            e.setCancelled(true);
            return;
        }
        State hitter = states.get(e.getDamager().getUniqueId());
        if (hitter != null && System.currentTimeMillis() < hitter.disarmedUntil) {
            e.setCancelled(true);
            return;
        }
        if (!(e.getEntity() instanceof LivingEntity target) || target instanceof ArmorStand) return;

        Player p = null;
        if (e.getDamager() instanceof Player pl && e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
            ItemStack hand = pl.getInventory().getItemInMainHand();
            if (hand.getType().name().endsWith("_SWORD") && Items.has(hand, items.gambler)
                    && charge.getOrDefault(pl.getUniqueId(), 0f) >= 0.9f) p = pl;
        } else if (e.getDamager() instanceof AbstractArrow a && a.getShooter() instanceof Player pl
                && Items.has(a, items.gambler)) p = pl;

        // Khiên gai của người bị đánh
        State def = states.get(target.getUniqueId());
        if (def != null && System.currentTimeMillis() < def.thornsUntil) {
            Entity src = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity s ? s : e.getDamager();
            double back = e.getDamage() * def.thorns;
            if (src instanceof LivingEntity l && src != target) later(() -> l.damage(back));
        }

        if (p != null && p != target) roll(p, target, e);
    }

    private String pick(String path) {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection(path);
        int total = 0;
        for (String k : s.getKeys(false)) total += s.getInt(k);
        int r = ThreadLocalRandom.current().nextInt(total);
        for (String k : s.getKeys(false)) {
            r -= s.getInt(k);
            if (r < 0) return k;
        }
        throw new IllegalStateException(path);
    }

    private void say(Player p, String msg, NamedTextColor c) { p.sendActionBar(Items.text(msg, c)); }

    private void roll(Player p, LivingEntity t, EntityDamageByEntityEvent e) {
        State s = state(p);
        long now = System.currentTimeMillis();
        if (now - s.time > plugin.getConfig().getInt("streak-timeout-seconds") * 1000L) {
            s.win = s.lose = 0;
            s.last = null;
        }
        s.time = now;

        if (ThreadLocalRandom.current().nextDouble() < plugin.getConfig().getDouble("win-chance")) {
            s.lose = 0;
            s.win++;
            String fx = pick("good");
            boolean rare = fx.equals(s.last); // cùng hiệu ứng 2 lần liền -> SIÊU (cấp 4)
            s.last = fx;
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, Math.min(2f, 0.6f + s.win * 0.25f));
            if (s.win < 2) {
                say(p, "Đang nạp... (" + fx + ")", NamedTextColor.YELLOW);
                return;
            }
            int lv = rare ? 3 : Math.min(s.win - 2, 2);
            say(p, (rare ? "★ SIÊU " : "") + fx + " cấp " + (lv + 1) + " | chuỗi " + s.win,
                    rare ? NamedTextColor.LIGHT_PURPLE : NamedTextColor.GREEN);
            good(fx, lv, p, t, e, s);
        } else {
            s.win = 0;
            s.last = null;
            s.lose++;
            if (s.lose < 2) {
                say(p, "Xịt!", NamedTextColor.GRAY);
                return;
            }
            String fx = pick("bad");
            say(p, "XUI: " + fx, NamedTextColor.RED);
            bad(fx, p, t, e.getDamage());
        }
    }

    private static void effect(LivingEntity e, PotionEffectType type, int seconds, int amp) {
        e.addPotionEffect(new PotionEffect(type, seconds * 20, amp));
    }

    private static void heal(LivingEntity e, double amount) {
        double max = e.getAttribute(Attribute.MAX_HEALTH).getValue();
        if (!e.isDead()) e.setHealth(Math.min(max, e.getHealth() + amount));
    }

    static double speedFor(double height) {
        for (double v = 0.4; v < 8; v += 0.02) {
            double y = 0, vy = v;
            while (vy > 0) {
                y += vy;
                vy = (vy - 0.08) * 0.98;
            }
            if (y >= height) return v;
        }
        return 8;
    }

    private void good(String fx, int lv, Player p, LivingEntity t, EntityDamageByEntityEvent e, State s) {
        int[] sec = {3, 5, 7, 10};
        switch (fx) {
            case "CRIT" -> e.setDamage(e.getDamage() * new double[]{1.5, 2, 3, 4}[lv]);
            case "LIFESTEAL" -> heal(p, e.getDamage() * new double[]{0.2, 0.35, 0.5, 1}[lv]);
            case "THORNS" -> {
                s.thorns = new double[]{0.3, 0.5, 0.7, 1}[lv];
                s.thornsUntil = System.currentTimeMillis() + 5000;
            }
            case "LIGHTNING" -> {
                int n = new int[]{1, 2, 3, 5}[lv];
                for (int i = 0; i < n; i++) t.getWorld().strikeLightningEffect(t.getLocation());
                e.setDamage(e.getDamage() + 4 * n);
            }
            case "FREEZE" -> effect(t, PotionEffectType.SLOWNESS, new int[]{2, 3, 4, 6}[lv], 5);
            case "LAUNCH" -> {
                double v = speedFor(new int[]{4, 6, 8, 12}[lv]);
                later(() -> t.setVelocity(new Vector(0, v, 0)));
            }
            case "BURN" -> t.setFireTicks(sec[lv] * 20);
            case "POISON" -> effect(t, PotionEffectType.POISON, sec[lv], 0);
            case "DISARM" -> state(t).disarmedUntil = System.currentTimeMillis() + (lv + 1) * 1000L;
            case "INVIS" -> effect(p, PotionEffectType.INVISIBILITY, new int[]{2, 4, 6, 10}[lv], 0);
            case "EXPLODE" -> {
                boomFx(t.getLocation());
                e.setDamage(e.getDamage() + new int[]{4, 6, 8, 12}[lv]);
            }
            case "JACKPOT" -> {
                e.setDamage(e.getDamage() * new int[]{3, 4, 5, 10}[lv]);
                heal(p, 1000);
                Firework f = p.getWorld().spawn(p.getLocation(), Firework.class);
                FireworkMeta m = f.getFireworkMeta();
                m.addEffect(FireworkEffect.builder().withColor(Color.YELLOW, Color.RED).with(FireworkEffect.Type.BALL_LARGE).build());
                f.setFireworkMeta(m);
                Items.tag(f, items.gambler);
                f.detonate();
                Bukkit.broadcast(Items.text("🎰 " + p.getName() + " trúng JACKPOT!", NamedTextColor.GOLD));
            }
        }
    }

    private void bad(String fx, Player p, LivingEntity t, double damage) {
        switch (fx) {
            case "BACKFIRE" -> later(() -> p.damage(damage * 0.5));
            case "SLOW" -> effect(p, PotionEffectType.SLOWNESS, 3, 1);
            case "HUNGER" -> p.setFoodLevel(Math.max(0, p.getFoodLevel() - 6));
            case "BLIND" -> effect(p, PotionEffectType.BLINDNESS, 3, 0);
            case "HEAL_ENEMY" -> later(() -> heal(t, 6));
            case "SWAP" -> later(() -> {
                if (!p.getWorld().equals(t.getWorld()) || t.isDead()) return;
                Location a = p.getLocation(), b = t.getLocation();
                p.teleport(b);
                t.teleport(a);
            });
            case "ZOMBIE" -> {
                for (int i = 0; i < 2; i++) p.getWorld().spawn(p.getLocation(), Zombie.class).setTarget(p);
            }
            case "DROP" -> later(() -> {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (!Items.has(hand, items.gambler) || p.isDead()) return;
                Item drop = p.getWorld().dropItemNaturally(p.getLocation(), hand.clone());
                drop.setOwner(p.getUniqueId()); // chỉ chủ nhặt lại được
                drop.setPickupDelay(40);
                p.getInventory().setItemInMainHand(null);
                effect(p, PotionEffectType.GLOWING, 10, 0);
            });
        }
    }

    private static void boomFx(Location l) {
        l.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, l, 1);
        l.getWorld().playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1f);
    }

    // Sách nổ: không phá block, chỉ hất tung
    @EventHandler(ignoreCancelled = true)
    public void onArrow(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof AbstractArrow a) || !Items.has(a, items.boom)) return;
        a.getPersistentDataContainer().remove(items.boom);
        Location l = e.getHitEntity() != null ? e.getHitEntity().getLocation() : a.getLocation();
        boomFx(l);
        double r = plugin.getConfig().getDouble("boom.radius");
        double v = speedFor(plugin.getConfig().getDouble("boom.height"));
        List<LivingEntity> hit = new ArrayList<>();
        for (LivingEntity t : l.getWorld().getNearbyLivingEntities(l, r))
            if (!t.equals(a.getShooter()) && !(t instanceof ArmorStand)
                    && !(t instanceof Player pl && pl.getGameMode() == GameMode.SPECTATOR)) hit.add(t);
        later(() -> {
            for (LivingEntity t : hit) {
                t.setVelocity(new Vector(0, v, 0));
                if (!plugin.getConfig().getBoolean("boom.fall-damage"))
                    state(t).noFallUntil = System.currentTimeMillis() + 10000;
            }
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        State s = states.get(e.getEntity().getUniqueId());
        if (s != null && System.currentTimeMillis() < s.noFallUntil) {
            s.noFallUntil = 0;
            e.setCancelled(true);
        }
    }
}
