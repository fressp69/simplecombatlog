package dev.combatlog;

import java.util.*;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class CombatLogPlugin extends JavaPlugin implements Listener {
    private static final class Tag {
        long end;
        int lastShown = -1;
        BossBar bar;
    }

    private final Map<UUID, Tag> tags = new HashMap<>();
    private Zombify zombify;
    private BoxIn boxIn;
    private int seconds;
    private String display, punishment;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        seconds = Math.max(1, getConfig().getInt("combat-seconds", 30));
        display = getConfig().getString("display", "BOSSBAR").toUpperCase(Locale.ROOT);
        punishment = getConfig().getString("punishment", "ZOMBIFY").toUpperCase(Locale.ROOT);
        zombify = new Zombify(this);
        boxIn = new BoxIn(this);
        for (Listener l : new Listener[]{this, zombify, boxIn}) {
            getServer().getPluginManager().registerEvents(l, this);
        }
        getServer().getScheduler().runTaskTimer(this, this::tick, 1L, 5L);
    }

    @Override
    public void onDisable() {
        for (UUID id : new ArrayList<>(tags.keySet())) untag(id);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        Entity cause = e.getDamageSource().getCausingEntity();
        if (cause instanceof Tameable pet && pet.getOwner() instanceof Player owner) cause = owner;
        if (!(cause instanceof Player attacker) || attacker.equals(victim)) return;
        if (!canTag(attacker) || !canTag(victim)) return;
        tag(attacker);
        tag(victim);
    }

    private boolean canTag(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    private void tag(Player p) {
        Tag t = tags.computeIfAbsent(p.getUniqueId(), id -> new Tag());
        t.end = System.currentTimeMillis() + seconds * 1000L;
        t.lastShown = -1;
        if (t.bar == null && !display.equals("CHAT")) {
            t.bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
            p.showBossBar(t.bar);
        }
        // Chat players hear about a new fight at once, not on every hit
        if (!display.equals("BOSSBAR") && !p.hasMetadata("combatlog")) {
            p.setMetadata("combatlog", new org.bukkit.metadata.FixedMetadataValue(this, true));
            chat(p, "You are in combat! Don't log out for " + seconds + "s.", NamedTextColor.RED);
            t.lastShown = seconds;
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (UUID id : new ArrayList<>(tags.keySet())) {
            Player p = Bukkit.getPlayer(id);
            Tag t = tags.get(id);
            long ms = t.end - now;
            if (p == null || ms <= 0) {
                untag(id);
                if (p != null) chat(p, "You are no longer in combat.", NamedTextColor.GREEN);
                continue;
            }
            int left = (int) Math.ceil(ms / 1000.0);
            if (t.bar != null) {
                t.bar.name(Component.text("In combat: " + left + "s", NamedTextColor.RED));
                t.bar.progress(Math.min(1f, ms / (seconds * 1000f)));
            }
            if (!display.equals("BOSSBAR") && left % 10 == 0 && left != t.lastShown) {
                chat(p, "Combat timer: " + left + "s", NamedTextColor.YELLOW);
                t.lastShown = left;
            }
        }
    }

    private void chat(Player p, String text, NamedTextColor color) {
        p.sendMessage(Component.text(text, color));
    }

    private void untag(UUID id) {
        Tag t = tags.remove(id);
        Player p = Bukkit.getPlayer(id);
        if (p == null) return;
        p.removeMetadata("combatlog", this);
        if (t != null && t.bar != null) p.hideBossBar(t.bar);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        untag(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Tag t = tags.get(p.getUniqueId());
        boolean tagged = t != null && t.end > System.currentTimeMillis();
        untag(p.getUniqueId());
        if (!tagged || p.isDead() || Bukkit.isStopping()) return;
        if (e.getReason() == PlayerQuitEvent.QuitReason.KICKED && !getConfig().getBoolean("punish-kicks")) return;

        if (punishment.equals("BOXIN")) boxIn.create(p.getLocation());
        else zombify.create(p);
        Bukkit.broadcast(Component.text(p.getName() + " logged out during combat!", NamedTextColor.RED));
    }
}

