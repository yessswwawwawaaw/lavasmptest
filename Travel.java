package me.lava;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/** Homes, spawn, teleport requests and combat rules. */
final class Travel implements CommandExecutor, Listener {
    private record Request(UUID from, boolean here, long expires) {}

    private final LavaCore plugin;
    private final Data data;
    private final Map<UUID, Long> combat = new HashMap<>();
    private final Map<UUID, Request> requests = new HashMap<>();
    private final Set<UUID> warming = new HashSet<>();

    Travel(LavaCore plugin, Data data) {
        this.plugin = plugin;
        this.data = data;
    }

    private boolean tagged(Player p) { return combat.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis(); }

    private void teleport(Player p, Supplier<Location> destination) {
        if (tagged(p)) { p.sendMessage("You are in combat"); return; }
        if (!warming.add(p.getUniqueId())) { p.sendMessage("Already teleporting"); return; }
        Location start = p.getLocation();
        long seconds = plugin.getConfig().getLong("warmup-seconds");
        p.sendMessage("Teleporting in " + seconds + "s. Don't move.");
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            warming.remove(p.getUniqueId());
            Location to = destination.get();
            if (!p.isOnline() || p.isDead() || to == null || to.getWorld() == null) return;
            if (tagged(p) || !p.getWorld().equals(start.getWorld()) || p.getLocation().distanceSquared(start) > 0.25)
                p.sendMessage("Teleport cancelled");
            else p.teleportAsync(to);
        }, seconds * 20);
    }

    private int homeLimit(Player p) {
        for (int n = 50; n > 0; n--) if (p.hasPermission("lavacore.homes." + n)) return n;
        return plugin.getConfig().getInt("default-homes");
    }

    private void request(Player from, Player to, boolean here) {
        long seconds = plugin.getConfig().getLong("tpa-expire-seconds");
        Request r = new Request(from.getUniqueId(), here, System.currentTimeMillis() + seconds * 1000);
        requests.put(to.getUniqueId(), r);
        from.sendMessage("Request sent");
        String text = from.getName() + (here ? " wants you to teleport to them" : " wants to teleport to you");
        if (Bukkit.getPluginManager().isPluginEnabled("floodgate") && Bedrock.is(to.getUniqueId())) {
            Bedrock.ask(to.getUniqueId(), "Teleport request", text, yes -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (requests.get(to.getUniqueId()) == r) answer(to, yes); // ignore an outdated popup
            }));
        } else {
            to.sendMessage(Component.text(text + " ")
                    .append(Component.text("[Accept] ", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/tpaccept")))
                    .append(Component.text("[Deny]", NamedTextColor.RED).clickEvent(ClickEvent.runCommand("/tpdeny"))));
        }
    }

    private void answer(Player p, boolean yes) {
        Request r = requests.remove(p.getUniqueId());
        Player from = r == null ? null : Bukkit.getPlayer(r.from());
        if (from == null || r.expires() < System.currentTimeMillis()) { p.sendMessage("No active request"); return; }
        if (!yes) { from.sendMessage("Request denied"); return; }
        if (r.here()) teleport(p, () -> from.isOnline() ? from.getLocation() : null);
        else teleport(from, () -> p.isOnline() ? p.getLocation() : null);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;
        UUID id = p.getUniqueId();
        String home = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "home";
        switch (cmd.getName()) {
            case "sethome" -> {
                if (!home.matches("[a-z0-9_]{1,16}")) p.sendMessage("Use letters, numbers or _");
                else if (!data.homes(id).containsKey(home) && data.homes(id).size() >= homeLimit(p)) p.sendMessage("Home limit reached");
                else { data.setHome(id, home, p.getLocation()); p.sendMessage("Home saved: " + home); }
            }
            case "home" -> {
                Data.Home h = data.homes(id).get(home);
                if (h == null) p.sendMessage("Your homes: " + String.join(", ", data.homes(id).keySet()));
                else teleport(p, () -> Bukkit.getWorld(h.world()) == null ? null
                        : new Location(Bukkit.getWorld(h.world()), h.x(), h.y(), h.z(), h.yaw(), h.pitch()));
            }
            case "delhome" -> p.sendMessage(data.deleteHome(id, home) ? "Home deleted" : "No such home");
            case "spawn" -> teleport(p, () -> Bukkit.getWorlds().get(0).getSpawnLocation());
            case "tpa", "tpahere" -> {
                Player to = args.length == 1 ? Bukkit.getPlayerExact(args[0]) : null;
                if (to == null || to.equals(p)) p.sendMessage("Player not found");
                else request(p, to, cmd.getName().equals("tpahere"));
            }
            case "tpaccept" -> answer(p, true);
            case "tpdeny" -> answer(p, false);
        }
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        Entity source = e.getDamager();
        if (source instanceof Projectile shot && shot.getShooter() instanceof Player shooter) source = shooter;
        if (!(source instanceof Player attacker) || attacker.equals(victim)) return;
        long until = System.currentTimeMillis() + plugin.getConfig().getLong("combat-seconds") * 1000;
        for (Player p : new Player[]{victim, attacker}) {
            if (!tagged(p)) p.sendMessage("You are in combat. Don't log out!");
            combat.put(p.getUniqueId(), until);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        requests.remove(p.getUniqueId());
        if (tagged(p) && e.getReason() == PlayerQuitEvent.QuitReason.DISCONNECTED && !Bukkit.isStopping()) p.setHealth(0);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player dead = e.getEntity(), killer = dead.getKiller();
        combat.remove(dead.getUniqueId());
        if (killer == null) return;
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        meta.setOwningPlayer(dead);
        meta.setLore(List.of("Killed by " + killer.getName(), Instant.now().toString().substring(0, 10)));
        head.setItemMeta(meta);
        dead.getWorld().dropItemNaturally(dead.getLocation(), head);
    }
}
