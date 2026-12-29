package me.lava;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.Location;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;

/** Reads come from memory; writes go to SQLite on one background thread, in order. */
final class Data {
    static final long MAX = 1_000_000_000_000_000L;
    record Account(String name, long money) {}
    record Home(String world, double x, double y, double z, float yaw, float pitch) {}

    private final LavaCore plugin;
    private final HikariDataSource db;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Map<UUID, Account> accounts = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Home>> homes = new ConcurrentHashMap<>();

    Data(LavaCore plugin) {
        this.plugin = plugin;
        plugin.getDataFolder().mkdirs();
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl("jdbc:sqlite:" + plugin.getDataFolder() + "/data.db");
        cfg.setDriverClassName("org.sqlite.JDBC");
        cfg.setMaximumPoolSize(1);
        db = new HikariDataSource(cfg);
        try (Connection c = db.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS account(id TEXT PRIMARY KEY, name TEXT, money INTEGER)");
            s.execute("CREATE TABLE IF NOT EXISTS home(id TEXT, label TEXT, world TEXT, x REAL, y REAL, z REAL, yaw REAL, pitch REAL, PRIMARY KEY(id, label))");
            try (ResultSet r = s.executeQuery("SELECT * FROM account")) {
                while (r.next()) accounts.put(UUID.fromString(r.getString(1)), new Account(r.getString(2), r.getLong(3)));
            }
            try (ResultSet r = s.executeQuery("SELECT * FROM home")) {
                while (r.next()) homes(UUID.fromString(r.getString(1))).put(r.getString(2),
                        new Home(r.getString(3), r.getDouble(4), r.getDouble(5), r.getDouble(6), r.getFloat(7), r.getFloat(8)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not open database", e);
        }
    }

    private void write(String sql, Object... args) {
        writer.execute(() -> {
            try (Connection c = db.getConnection(); PreparedStatement p = c.prepareStatement(sql)) {
                for (int i = 0; i < args.length; i++) p.setObject(i + 1, args[i]);
                p.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Save failed", e);
            }
        });
    }

    private synchronized void put(UUID id, Account a) {
        accounts.put(id, a);
        write("INSERT OR REPLACE INTO account VALUES(?,?,?)", id.toString(), a.name(), a.money());
    }

    synchronized Account account(UUID id, String name) {
        Account a = accounts.get(id);
        if (a == null) put(id, a = new Account(name, plugin.getConfig().getLong("starting-money")));
        else if (name != null && !name.equals(a.name())) put(id, a = new Account(name, a.money()));
        return a;
    }

    /** Adds (or removes) money. Returns false, changing nothing, if the result would be invalid. */
    synchronized boolean add(UUID id, long delta) {
        Account a = account(id, null);
        long next = a.money() + delta;
        if (next < 0 || next > MAX) return false;
        put(id, new Account(a.name(), next));
        return true;
    }

    UUID find(String name) {
        return accounts.entrySet().stream().filter(e -> name.equalsIgnoreCase(e.getValue().name()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }

    List<Account> top(int limit) {
        return accounts.values().stream().sorted(Comparator.comparingLong(Account::money).reversed()).limit(limit).toList();
    }

    Map<String, Home> homes(UUID id) {
        return homes.computeIfAbsent(id, k -> new ConcurrentHashMap<>());
    }

    void setHome(UUID id, String label, Location l) {
        Home h = new Home(l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
        homes(id).put(label, h);
        write("INSERT OR REPLACE INTO home VALUES(?,?,?,?,?,?,?,?)", id.toString(), label, h.world(), h.x(), h.y(), h.z(), h.yaw(), h.pitch());
    }

    boolean deleteHome(UUID id, String label) {
        if (homes(id).remove(label) == null) return false;
        write("DELETE FROM home WHERE id=? AND label=?", id.toString(), label);
        return true;
    }

    void close() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(10, TimeUnit.SECONDS)) plugin.getLogger().severe("Some data was not saved in time");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        db.close();
    }
}
