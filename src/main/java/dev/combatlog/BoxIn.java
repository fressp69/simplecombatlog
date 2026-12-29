package dev.combatlog;

import java.io.File;
import java.io.IOException;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;

/** boxes.yml: boxId -> expires, world, blocks ("x,y,z" -> original block data). */
final class BoxIn implements Listener {
    private final CombatLogPlugin plugin;
    private final File file;
    private final YamlConfiguration data;

    BoxIn(CombatLogPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "boxes.yml");
        data = YamlConfiguration.loadConfiguration(file);
        Bukkit.getScheduler().runTaskTimer(plugin, this::expire, 20L, 20L);
    }

    void create(Location loc) {
        World world = loc.getWorld();
        String id = UUID.randomUUID().toString();
        Map<String, String> originals = new LinkedHashMap<>();
        for (int dy = -1; dy <= 3; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int y = loc.getBlockY() + dy;
                    if (y < world.getMinHeight() || y >= world.getMaxHeight()) continue;
                    Block b = world.getBlockAt(loc.getBlockX() + dx, y, loc.getBlockZ() + dz);
                    // Never overwrite containers, bedrock, portal frames etc.
                    if (b.getState() instanceof TileState || b.getType().getHardness() < 0) continue;
                    String pos = b.getX() + "," + b.getY() + "," + b.getZ();
                    // If an older box holds this block, take over its true original
                    String original = claim(world, pos);
                    originals.put(pos, original != null ? original : b.getBlockData().getAsString());

                    boolean shell = Math.abs(dx) == 2 || Math.abs(dz) == 2 || dy == -1 || dy == 3;
                    Material type = shell ? Material.OBSIDIAN
                            : (dx == 0 && dz == 0 && dy == 1) ? Material.COBWEB : Material.AIR;
                    b.setType(type, false);
                }
            }
        }
        data.set(id + ".expires", System.currentTimeMillis()
                + plugin.getConfig().getLong("box-seconds", 300) * 1000L);
        data.set(id + ".world", world.getName());
        originals.forEach((pos, block) -> data.set(id + ".blocks." + pos, block));
        save();
    }

    private String claim(World world, String pos) {
        for (String id : data.getKeys(false)) {
            if (!world.getName().equals(data.getString(id + ".world"))) continue;
            String original = data.getString(id + ".blocks." + pos);
            if (original != null) {
                data.set(id + ".blocks." + pos, null);
                return original;
            }
        }
        return null;
    }

    private void expire() {
        for (String id : new ArrayList<>(data.getKeys(false))) {
            if (System.currentTimeMillis() < data.getLong(id + ".expires")) continue;
            World world = Bukkit.getWorld(data.getString(id + ".world", ""));
            if (world == null) continue;
            ConfigurationSection blocks = data.getConfigurationSection(id + ".blocks");
            if (blocks != null) {
                for (String pos : blocks.getKeys(false)) {
                    String[] c = pos.split(",");
                    Block b = world.getBlockAt(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]));
                    // Don't destroy a chest someone placed inside the box
                    if (b.getState() instanceof TileState) continue;
                    b.setBlockData(Bukkit.createBlockData(blocks.getString(pos)), false);
                }
            }
            data.set(id, null);
            save();
        }
    }

    // Box blocks can be mined, but drop nothing, so they can't be farmed
    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (b.getType() != Material.OBSIDIAN && b.getType() != Material.COBWEB) return;
        String path = ".blocks." + b.getX() + "," + b.getY() + "," + b.getZ();
        for (String id : data.getKeys(false)) {
            if (b.getWorld().getName().equals(data.getString(id + ".world")) && data.contains(id + path)) {
                e.setDropItems(false);
                return;
            }
        }
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("Could not save boxes.yml: " + ex.getMessage());
        }
    }
}

