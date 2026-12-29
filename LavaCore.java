package me.lava;

import org.bukkit.plugin.java.JavaPlugin;

public final class LavaCore extends JavaPlugin {
    private Data data;
    private Shop shop;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        data = new Data(this);
        shop = new Shop(this, data);
        Travel travel = new Travel(this, data);
        for (String c : new String[]{"bal", "baltop", "pay", "worth", "sell", "sellhand", "sellall"})
            getCommand(c).setExecutor(shop);
        for (String c : new String[]{"sethome", "home", "delhome", "spawn", "tpa", "tpahere", "tpaccept", "tpdeny"})
            getCommand(c).setExecutor(travel);
        getServer().getPluginManager().registerEvents(shop, this);
        getServer().getPluginManager().registerEvents(travel, this);
        if (getServer().getPluginManager().getPlugin("Vault") != null) VaultHook.register(this, data);
    }

    @Override
    public void onDisable() {
        if (shop != null) shop.closeAll();
        if (data != null) data.close();
    }
}
