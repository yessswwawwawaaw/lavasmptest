package me.lava;

import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.*;

import java.math.BigDecimal;
import java.util.*;

final class Shop implements CommandExecutor, Listener {
    private static final class SellMenu implements InventoryHolder {
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    private final LavaCore plugin;
    private final Data data;

    Shop(LavaCore plugin, Data data) {
        this.plugin = plugin;
        this.data = data;
    }

    static String money(long n) { return "$" + String.format(Locale.US, "%,d", n); }

    static long parse(String text) {
        String s = text.toLowerCase(Locale.ROOT).replace(",", "");
        if (!s.matches("\\d{1,15}(\\.\\d{1,3})?[kmb]?")) return -1;
        long unit = switch (s.charAt(s.length() - 1)) { case 'k' -> 1_000L; case 'm' -> 1_000_000L; case 'b' -> 1_000_000_000L; default -> 1L; };
        BigDecimal v = new BigDecimal(s.replaceAll("[kmb]", "")).multiply(BigDecimal.valueOf(unit));
        return v.compareTo(BigDecimal.ONE) < 0 || v.compareTo(BigDecimal.valueOf(Data.MAX)) > 0 ? -1 : v.longValue();
    }

    private long worth(ItemStack item) {
        if (item == null || item.getType().isAir() || item.hasItemMeta()) return 0; // never sell named or enchanted items
        return Math.max(0, plugin.getConfig().getLong("worth." + item.getType().name())) * item.getAmount();
    }

    /** Sells what it can from these slots and returns the new slot contents. */
    private ItemStack[] sell(Player p, ItemStack[] slots) {
        long total = 0;
        for (int i = 0; i < slots.length; i++) {
            long value = worth(slots[i]);
            if (value > 0 && data.add(p.getUniqueId(), value)) {
                total += value;
                slots[i] = null;
            }
        }
        p.sendMessage(total > 0 ? "Sold for " + money(total) : "Nothing sellable");
        return slots;
    }

    private void finish(Player p, Inventory menu) {
        for (ItemStack left : sell(p, menu.getContents()))
            if (left != null)
                p.getInventory().addItem(left).values().forEach(extra -> p.getWorld().dropItemNaturally(p.getLocation(), extra));
        menu.clear();
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof SellMenu && e.getPlayer() instanceof Player p) finish(p, e.getInventory());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) { data.account(e.getPlayer().getUniqueId(), e.getPlayer().getName()); }

    void closeAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Inventory top = p.getOpenInventory().getTopInventory();
            if (top.getHolder() instanceof SellMenu) {
                finish(p, top);
                p.closeInventory();
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equals("baltop")) {
            int rank = 1;
            for (Data.Account a : data.top(10)) sender.sendMessage(rank++ + ". " + a.name() + " " + money(a.money()));
            return true;
        }
        if (!(sender instanceof Player p)) return true;
        UUID me = p.getUniqueId();
        switch (cmd.getName()) {
            case "bal" -> {
                UUID id = args.length == 0 ? me : data.find(args[0]);
                if (id == null) p.sendMessage("Unknown player");
                else p.sendMessage("Balance: " + money(data.account(id, null).money()));
            }
            case "pay" -> {
                if (args.length != 2) return false;
                UUID to = data.find(args[0]);
                long amount = parse(args[1]);
                if (to == null || to.equals(me) || amount < 1) p.sendMessage("Invalid player or amount");
                else if (data.account(to, null).money() > Data.MAX - amount) p.sendMessage("Their balance is full");
                else if (!data.add(me, -amount)) p.sendMessage("Not enough money");
                else {
                    data.add(to, amount);
                    p.sendMessage("Paid " + args[0] + " " + money(amount));
                    Player target = Bukkit.getPlayer(to);
                    if (target != null) target.sendMessage(p.getName() + " paid you " + money(amount));
                }
            }
            case "worth" -> p.sendMessage("This stack sells for " + money(worth(p.getInventory().getItemInMainHand())));
            case "sellhand" -> p.getInventory().setItemInMainHand(sell(p, new ItemStack[]{p.getInventory().getItemInMainHand()})[0]);
            case "sellall" -> p.getInventory().setStorageContents(sell(p, p.getInventory().getStorageContents()));
            case "sell" -> {
                SellMenu holder = new SellMenu();
                holder.inventory = Bukkit.createInventory(holder, 54, "Drop items, close to sell");
                p.openInventory(holder.inventory);
            }
        }
        return true;
    }
}
