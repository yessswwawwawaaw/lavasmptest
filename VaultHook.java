package me.lava;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.ServicePriority;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;

/** Exposes balances to other plugins. A proxy avoids dozens of near-identical overloads. */
final class VaultHook {
    static void register(LavaCore plugin, Data data) {
        Object economy = Proxy.newProxyInstance(plugin.getClass().getClassLoader(), new Class<?>[]{Economy.class}, (self, method, args) -> {
            String name = method.getName();
            UUID id = null;
            if (args != null && args.length > 0 && args[0] instanceof OfflinePlayer p) id = p.getUniqueId();
            else if (args != null && args.length > 0 && args[0] instanceof String s) id = data.find(s);
            return switch (name) {
                case "isEnabled" -> true;
                case "getName", "toString" -> "LavaCore";
                case "hashCode" -> System.identityHashCode(self);
                case "equals" -> self == args[0];
                case "hasBankSupport" -> false;
                case "fractionalDigits" -> 0;
                case "currencyNamePlural", "currencyNameSingular" -> "dollars";
                case "format" -> Shop.money((long) Math.floor((Double) args[0]));
                case "getBanks" -> List.of();
                case "hasAccount" -> id != null;
                case "createPlayerAccount" -> {
                    if (id != null) data.account(id, Bukkit.getOfflinePlayer(id).getName());
                    yield id != null;
                }
                case "getBalance" -> id == null ? 0d : (double) data.account(id, null).money();
                case "has" -> id != null && data.account(id, null).money() >= (Double) args[args.length - 1];
                case "withdrawPlayer", "depositPlayer" -> {
                    double amount = (Double) args[args.length - 1];
                    boolean take = name.equals("withdrawPlayer");
                    long whole = (long) (take ? Math.ceil(amount) : Math.floor(amount));
                    boolean ok = id != null && amount >= 0 && data.add(id, take ? -whole : whole);
                    yield new EconomyResponse(ok ? whole : 0, id == null ? 0 : data.account(id, null).money(),
                            ok ? ResponseType.SUCCESS : ResponseType.FAILURE, ok ? "" : "Transaction refused");
                }
                default -> new EconomyResponse(0, 0, ResponseType.NOT_IMPLEMENTED, "Banks are not supported");
            };
        });
        Bukkit.getServicesManager().register(Economy.class, (Economy) economy, plugin, ServicePriority.Normal);
    }
}
