package dev.combatlog;

import java.io.File;
import java.io.IOException;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/** Records live in zombies.yml, keyed by the logger's UUID, so they survive restarts. */
final class Zombify implements Listener {
    private static final EquipmentSlot[] ARMOR = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
            EquipmentSlot.HAND, EquipmentSlot.OFF_HAND};
    private static final Set<EntityDamageEvent.DamageCause> ARMOR_CAUSES = EnumSet.of(
            EntityDamageEvent.DamageCause.ENTITY_ATTACK, EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK,
            EntityDamageEvent.DamageCause.PROJECTILE, EntityDamageEvent.DamageCause.ENTITY_EXPLOSION,
            EntityDamageEvent.DamageCause.BLOCK_EXPLOSION, EntityDamageEvent.DamageCause.CONTACT,
            EntityDamageEvent.DamageCause.LAVA, EntityDamageEvent.DamageCause.FIRE,
            EntityDamageEvent.DamageCause.HOT_FLOOR, EntityDamageEvent.DamageCause.CAMPFIRE,
            EntityDamageEvent.DamageCause.FALLING_BLOCK, EntityDamageEvent.DamageCause.LIGHTNING,
            EntityDamageEvent.DamageCause.THORNS);

    private final CombatLogPlugin plugin;
    private final NamespacedKey ownerKey;
    private final File file;
    private final YamlConfiguration data;

    Zombify(CombatLogPlugin plugin) {
        this.plugin = plugin;
        ownerKey = new NamespacedKey(plugin, "owner");
        file = new File(plugin.getDataFolder(), "zombies.yml");
        data = YamlConfiguration.loadConfiguration(file);
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("Could not save zombies.yml: " + ex.getMessage());
        }
    }

    void create(Player p) {
        double health = Math.max(1, plugin.getConfig().getDouble("zombie-health", 20));
        ItemStack[] contents = p.getInventory().getContents();
        Zombie zombie = p.getWorld().spawn(p.getLocation(), Zombie.class, false, z -> {
            z.setAdult();
            z.customName(Component.text(p.getName()));
            z.setCustomNameVisible(true);
            z.setRemoveWhenFarAway(false);
            z.setPersistent(true);
            z.setCanPickupItems(false);
            z.setShouldBurnInDay(false);
            z.getAttribute(Attribute.MAX_HEALTH).setBaseValue(health);
            z.setHealth(health);
            z.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, p.getUniqueId().toString());
            // Visual copies only: the real drops come from the saved inventory
            z.getEquipment().setArmorContents(p.getInventory().getArmorContents());
            z.getEquipment().setItemInMainHand(p.getInventory().getItemInMainHand());
            z.getEquipment().setItemInOffHand(p.getInventory().getItemInOffHand());
            for (org.bukkit.inventory.EquipmentSlot slot : new org.bukkit.inventory.EquipmentSlot[]{
                    org.bukkit.inventory.EquipmentSlot.HEAD, org.bukkit.inventory.EquipmentSlot.CHEST,
                    org.bukkit.inventory.EquipmentSlot.LEGS, org.bukkit.inventory.EquipmentSlot.FEET,
                    org.bukkit.inventory.EquipmentSlot.HAND, org.bukkit.inventory.EquipmentSlot.OFF_HAND}) {
                z.getEquipment().setDropChance(slot, 0f);
            }
        });
        if (!zombie.isValid()) {
            plugin.getLogger().warning("Zombie spawn was blocked (peaceful mode or another plugin).");
            return;
        }
        String key = p.getUniqueId().toString();
        data.set(key + ".zombie", zombie.getUniqueId().toString());
        data.set(key + ".location", zombie.getLocation());
        data.set(key + ".dead", false);
        data.set(key + ".held", p.getInventory().getHeldItemSlot());
        data.set(key + ".items", Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(contents)));
        save();
    }

    /** The record key if this entity is a logger's current, living zombie, otherwise null. */
    private String keyOf(Entity e) {
        String key = e.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        if (key == null || data.getBoolean(key + ".dead")) return null;
        return e.getUniqueId().toString().equals(data.getString(key + ".zombie")) ? key : null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(EntityDeathEvent e) {
        String key = keyOf(e.getEntity());
        if (key == null) return;
        sync(e.getEntity(), key); // final durability and totem state
        e.getDrops().clear();
        for (ItemStack item : items(key)) {
            if (item != null && !item.isEmpty() && !item.containsEnchantment(Enchantment.VANISHING_CURSE)) {
                e.getDrops().add(item);
            }
        }
        data.set(key + ".dead", true);
        data.set(key + ".items", null);
        save();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        String key = p.getUniqueId().toString();
        if (!data.contains(key)) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline() || !data.contains(key)) return;
            if (data.getBoolean(key + ".dead")) {
                p.getInventory().clear();
                p.setItemOnCursor(null);
                p.setHealth(0);
                p.sendMessage(Component.text("Your zombie was killed while you were gone."));
            } else {
                Location last = data.getLocation(key + ".location");
                last.getChunk().getEntities(); // forces the zombie to load
                Entity zombie = Bukkit.getEntity(UUID.fromString(data.getString(key + ".zombie")));
                p.teleport(zombie != null ? zombie.getLocation() : last);
                if (zombie instanceof LivingEntity living) {
                    sync(living, key);
                    zombie.remove();
                }
                applyGear(p, key);
                p.sendMessage(Component.text("You got back in time and kept your items."));
            }
            data.set(key, null);
            save();
        });
    }

    @EventHandler
    public void onUnload(EntitiesUnloadEvent e) {
        for (Entity entity : e.getEntities()) {
            String key = keyOf(entity);
            if (key != null) {
                if (entity instanceof LivingEntity living) sync(living, key);
                data.set(key + ".location", entity.getLocation());
                save();
            }
        }
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        // Remove leftover zombies whose record is already settled
        for (Entity entity : e.getEntities()) {
            if (entity.getPersistentDataContainer().has(ownerKey) && keyOf(entity) == null) entity.remove();
        }
    }

    private ItemStack[] items(String key) {
        return ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(data.getString(key + ".items")));
    }

    /** Inventory index behind each equipment slot, or -1 if unknown. */
    private int indexOf(EquipmentSlot slot, String key) {
        return switch (slot) {
            case FEET -> 36;
            case LEGS -> 37;
            case CHEST -> 38;
            case HEAD -> 39;
            case OFF_HAND -> 40;
            case HAND -> data.getInt(key + ".held", -1);
            default -> -1;
        };
    }

    /** Copies what the zombie is wearing and holding into the saved inventory. */
    private void sync(LivingEntity zombie, String key) {
        EntityEquipment gear = zombie.getEquipment();
        if (gear == null) return;
        ItemStack[] items = items(key);
        for (EquipmentSlot slot : SLOTS) {
            int i = indexOf(slot, key);
            if (i >= 0) items[i] = gear.getItem(slot);
        }
        data.set(key + ".items", Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(items)));
        save();
    }

    private void applyGear(Player p, String key) {
        ItemStack[] items = items(key);
        for (EquipmentSlot slot : SLOTS) {
            int i = indexOf(slot, key);
            if (i >= 0) p.getInventory().setItem(i, items[i]);
        }
    }

    private void syncNextTick(LivingEntity zombie) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            String key = keyOf(zombie);
            if (key != null && zombie.isValid() && !zombie.isDead()) sync(zombie, key);
        });
    }

    private void wear(LivingEntity zombie, EquipmentSlot slot, int amount) {
        ItemStack item = zombie.getEquipment().getItem(slot);
        if (item.isEmpty()) return;
        zombie.getEquipment().setItem(slot, item.damage(amount, zombie)); // respects Unbreaking
    }

    // Mobs don't wear down gear like players do, so do it by hand
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof LivingEntity zombie) || keyOf(zombie) == null) return;
        if (ARMOR_CAUSES.contains(e.getCause())) {
            int amount = Math.max(1, (int) (e.getDamage() / 4));
            boolean fire = e.getCause() == EntityDamageEvent.DamageCause.LAVA
                    || e.getCause() == EntityDamageEvent.DamageCause.FIRE
                    || e.getCause() == EntityDamageEvent.DamageCause.HOT_FLOOR
                    || e.getCause() == EntityDamageEvent.DamageCause.CAMPFIRE;
            for (EquipmentSlot slot : ARMOR) {
                Material type = zombie.getEquipment().getItem(slot).getType();
                if (type == Material.ELYTRA || (fire && type.name().startsWith("NETHERITE_"))) continue;
                wear(zombie, slot, amount);
            }
        }
        syncNextTick(zombie); // also catches a totem popping from either hand
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof LivingEntity zombie) || keyOf(zombie) == null) return;
        String type = zombie.getEquipment().getItemInMainHand().getType().name();
        int amount = 0;
        if (type.endsWith("_AXE") || type.endsWith("_PICKAXE") || type.endsWith("_SHOVEL")) amount = 2;
        else if (type.endsWith("_SWORD") || type.endsWith("_SPEAR") || type.endsWith("_HOE")
                || type.equals("TRIDENT") || type.equals("MACE")) amount = 1;
        if (amount == 0) return;
        wear(zombie, EquipmentSlot.HAND, amount);
        syncNextTick(zombie);
    }

    @EventHandler
    public void onTransform(EntityTransformEvent e) {
        if (keyOf(e.getEntity()) != null) e.setCancelled(true); // no turning into a drowned
    }

    @EventHandler
    public void onPortal(EntityPortalEvent e) {
        if (keyOf(e.getEntity()) != null) e.setCancelled(true);
    }
}

