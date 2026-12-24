package dev.lovelace.lovecore.economy;

import dev.lovelace.lovecore.api.content.ContentService;
import dev.lovelace.lovecore.api.economy.Denomination;
import dev.lovelace.lovecore.api.economy.LoveEconomy;
import dev.lovelace.lovecore.api.economy.MoneyParser;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.List;
import java.util.Optional;

/**
 * Валюта как физические предметы в инвентаре игрока.
 *
 * <p>Сами предметы отдаёт {@link ContentService}: свой модуль ресурсов или ItemsAdder, если он установлен.
 * Когда номинал не находится, баланс равен 0, а списание и выдача молча ничего не делают.</p>
 */
public final class PhysicalEconomy implements LoveEconomy {

    private String currencyName;
    /** Видимые номиналы: из них строятся сумма выдачи, сдача, глифы и обмен. */
    private volatile List<Denomination> denominations;
    /** Все номиналы, включая скрытые: по ним монета на руках опознаётся как деньги. */
    private volatile List<Denomination> allDenominations;
    private volatile double priceIndex = 1.0;
    private volatile int scaleVersion = 1;
    private final ContentService content;

    public PhysicalEconomy(Plugin plugin, ContentService content) {
        this.content = content;
        applyConfig(plugin);
    }

    private void applyConfig(Plugin plugin) {
        this.currencyName = plugin.getConfig().getString("economy.currency-name", "монет");
        List<Denomination> all = loadDenominations(plugin);
        Set<String> hidden = new HashSet<>();
        for (String id : plugin.getConfig().getStringList("economy.hidden-denominations")) {
            hidden.add(shortId(id).toLowerCase(Locale.ROOT));
        }
        List<Denomination> visible = new ArrayList<>();
        for (Denomination d : all) {
            if (!hidden.contains(shortId(d.itemId()).toLowerCase(Locale.ROOT))) visible.add(d);
        }
        if (visible.isEmpty()) {
            // A config that hides everything would make every payout vanish: ignore it.
            plugin.getLogger().warning("economy.hidden-denominations скрывает все номиналы - игнорирую.");
            visible = new ArrayList<>(all);
        }
        this.allDenominations = List.copyOf(all);
        this.denominations = List.copyOf(visible);
        warnIfDenominationsOutdated(plugin, all);
        double index = plugin.getConfig().getDouble("economy.price-index", 1.0);
        this.priceIndex = index > 0 && Double.isFinite(index) ? index : 1.0;
        this.scaleVersion = plugin.getConfig().getInt("economy.scale-version", 1);
    }

    /** Re-reads currency name and denominations from config.yml. */
    public void reload(Plugin plugin) {
        applyConfig(plugin);
    }

    /** Меняет индекс цен вживую и записывает его в config.yml ({@code /lovecoreadmin economy index}). */
    public void setPriceIndex(Plugin plugin, double index) {
        this.priceIndex = index;
        plugin.getConfig().set("economy.price-index", index);
        plugin.saveConfig();
    }

    /**
     * saveDefaultConfig() never touches an existing config.yml, so a server that set up LoveCore before the
     * 2026-10-03 ladder keeps the old coin values: every plugin amount (200 copper = 2 iron coins) then reads as a
     * different number of far more valuable coins. The values of the jar are compared with the ones in use and any
     * difference is logged; the file itself is never changed - the admin may have set them on purpose.
     */
    private static void warnIfDenominationsOutdated(Plugin plugin, List<Denomination> inUse) {
        try (java.io.InputStream in = plugin.getResource("config.yml")) {
            if (in == null) return;
            ConfigurationSection bundled = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                    new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))
                    .getConfigurationSection("economy.denominations");
            if (bundled == null) return;
            java.util.Map<String, Long> jar = new java.util.LinkedHashMap<>();
            for (String key : bundled.getKeys(false)) jar.put(shortId(key), bundled.getLong(key));
            java.util.Map<String, Long> disk = new java.util.LinkedHashMap<>();
            for (Denomination d : inUse) disk.put(shortId(d.itemId()), d.value());
            List<String> differences = denominationDifferences(disk, jar);
            if (!differences.isEmpty()) {
                plugin.getLogger().warning("economy.denominations в config.yml отличаются от поставляемых с jar: "
                        + String.join("; ", differences) + ". Суммы плагинов (в медных) от этого выглядят другим числом "
                        + "других монет. Если это не намеренно - поправьте config.yml и перезапустите сервер.");
            }
        } catch (java.io.IOException | RuntimeException e) {
            plugin.getLogger().fine("Не удалось сравнить номиналы с поставляемыми: " + e.getMessage());
        }
    }

    /** Human-readable differences between the coin values in use and the bundled ones; empty when they match. */
    static List<String> denominationDifferences(java.util.Map<String, Long> inUse, java.util.Map<String, Long> bundled) {
        List<String> out = new ArrayList<>();
        for (java.util.Map.Entry<String, Long> e : bundled.entrySet()) {
            Long now = inUse.get(e.getKey());
            if (now == null) out.add(e.getKey() + " нет в конфиге (в jar " + e.getValue() + ")");
            else if (!now.equals(e.getValue())) out.add(e.getKey() + "=" + now + " (в jar " + e.getValue() + ")");
        }
        for (String id : inUse.keySet()) {
            if (!bundled.containsKey(id)) out.add(id + " есть в конфиге, но нет в jar");
        }
        return out;
    }

    private static List<Denomination> loadDenominations(Plugin plugin) {
        List<Denomination> list = new ArrayList<>();
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("economy.denominations");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                list.add(new Denomination(key, section.getLong(key)));
            }
        }
        if (list.isEmpty()) {
            list.addAll(MoneyParser.STANDARD);
        }
        list.sort((a, b) -> Long.compare(b.value(), a.value()));
        return List.copyOf(list);
    }

    @Override
    public String currencyName() {
        return currencyName;
    }

    @Override
    public List<Denomination> denominations() {
        return denominations;
    }

    @Override
    public List<Denomination> allDenominations() {
        return allDenominations;
    }

    @Override
    public double priceIndex() {
        return priceIndex;
    }

    @Override
    public int economyScaleVersion() {
        return scaleVersion;
    }

    @Override
    public long balance(Player player) {
        long total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            long unit = valueOf(stack);
            if (unit > 0) {
                total += (long) stack.getAmount() * unit;
            }
        }
        return total;
    }

    @Override
    public boolean has(Player player, long amount) {
        return amount <= 0 || balance(player) >= amount;
    }

    @Override
    public boolean charge(Player player, long amount) {
        if (amount <= 0) {
            return true;
        }
        if (balance(player) < amount) {
            return false;
        }
        removeCoins(player, amount);
        return true;
    }

    @Override
    public void give(Player player, long amount) {
        if (amount <= 0) {
            return;
        }
        for (ItemStack coin : breakdown(amount)) {
            for (ItemStack extra : player.getInventory().addItem(coin).values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), extra);
            }
        }
    }

    @Override
    public boolean canFit(Player player, long amount) {
        if (amount <= 0) {
            return true;
        }
        ItemStack[] simulated = player.getInventory().getStorageContents().clone();
        for (int i = 0; i < simulated.length; i++) {
            if (simulated[i] != null) {
                simulated[i] = simulated[i].clone();
            }
        }
        return simulateAdd(simulated, breakdown(amount));
    }

    /**
     * Списывает монеты с живого инвентаря, разменивая старший номинал при необходимости.
     * Сначала полностью применяет удаление в {@code storage} и записывает его обратно —
     * сдача выдаётся отдельным шагом {@link #give} уже после записи, а не по ходу разбора
     * снимка инвентаря: иначе выданная сдача потерялась бы под финальным {@code setStorageContents}.
     */
    private void removeCoins(Player player, long amount) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] storage = inventory.getStorageContents();
        long remaining = amount;
        long changeOwed = 0;

        List<Integer> coinSlots = new ArrayList<>();
        for (int i = 0; i < storage.length; i++) {
            if (valueOf(storage[i]) > 0) {
                coinSlots.add(i);
            }
        }
        coinSlots.sort(Comparator.comparingLong(slot -> valueOf(storage[slot])));

        for (int slot : coinSlots) {
            if (remaining <= 0) {
                break;
            }
            ItemStack stack = storage[slot];
            long unit = valueOf(stack);
            long stackValue = (long) stack.getAmount() * unit;

            if (stackValue <= remaining) {
                remaining -= stackValue;
                storage[slot] = null;
            } else {
                long itemsNeeded = (remaining + unit - 1) / unit;
                changeOwed = itemsNeeded * unit - remaining;
                int newAmount = (int) (stack.getAmount() - itemsNeeded);
                if (newAmount > 0) {
                    ItemStack shrunk = stack.clone();
                    shrunk.setAmount(newAmount);
                    storage[slot] = shrunk;
                } else {
                    storage[slot] = null;
                }
                remaining = 0;
            }
        }

        inventory.setStorageContents(storage);
        player.updateInventory();
        if (changeOwed > 0) {
            give(player, changeOwed);
        }
    }

    private List<ItemStack> breakdown(long amount) {
        List<ItemStack> result = new ArrayList<>();
        long remaining = amount;
        for (Denomination denomination : denominations) {
            long count = remaining / denomination.value();
            if (count <= 0) {
                continue;
            }
            List<ItemStack> stacks = stacksOf(denomination.itemId(), count);
            if (stacks.isEmpty()) {
                // This denomination's ItemsAdder item didn't resolve (missing/renamed in the
                // item pack, bad config id, ...) — leave `remaining` untouched so the value
                // it represented falls through to smaller denominations instead of vanishing
                // silently. Only value actually turned into real items is subtracted below.
                continue;
            }
            remaining -= count * denomination.value();
            result.addAll(stacks);
        }
        return result;
    }

    private List<ItemStack> stacksOf(String itemId, long amount) {
        List<ItemStack> result = new ArrayList<>();
        ItemStack template = templateFor(itemId);
        if (template == null) {
            return result;
        }
        int maxStack = template.getMaxStackSize();
        long left = amount;
        while (left > 0) {
            int size = (int) Math.min(left, maxStack);
            ItemStack stack = template.clone();
            stack.setAmount(size);
            result.add(stack);
            left -= size;
        }
        return result;
    }

    @Override
    public Optional<ItemStack> coinStack(Denomination denomination, int amount) {
        if (denomination == null || amount <= 0) {
            return Optional.empty();
        }
        ItemStack template = templateFor(denomination.itemId());
        if (template == null) {
            return Optional.empty();
        }
        ItemStack stack = template.clone();
        stack.setAmount(Math.min(amount, template.getMaxStackSize()));
        return Optional.of(stack);
    }

    private ItemStack templateFor(String itemId) {
        return content.item(itemId).orElse(null);
    }

    @Override
    public long valueOf(ItemStack stack) {
        String id = content.itemId(stack).orElse(null);
        if (id == null) {
            return 0;
        }
        String shortId = shortId(id);
        for (Denomination denomination : allDenominations) {
            if (shortId(denomination.itemId()).equalsIgnoreCase(shortId)) {
                return denomination.value();
            }
        }
        return 0;
    }

    private static String shortId(String id) {
        int colon = id.indexOf(':');
        return colon >= 0 ? id.substring(colon + 1) : id;
    }

    /** Симуляция добавления монет в клон инвентаря — для {@link #canFit} без реальной выдачи. */
    private boolean simulateAdd(ItemStack[] storage, List<ItemStack> items) {
        for (ItemStack item : items) {
            int remainingAmount = item.getAmount();

            for (int i = 0; i < storage.length && remainingAmount > 0; i++) {
                if (storage[i] != null && storage[i].isSimilar(item)) {
                    int space = storage[i].getMaxStackSize() - storage[i].getAmount();
                    if (space > 0) {
                        int add = Math.min(space, remainingAmount);
                        storage[i].setAmount(storage[i].getAmount() + add);
                        remainingAmount -= add;
                    }
                }
            }

            for (int i = 0; i < storage.length && remainingAmount > 0; i++) {
                if (storage[i] == null || storage[i].getType() == Material.AIR) {
                    int add = Math.min(item.getMaxStackSize(), remainingAmount);
                    ItemStack placed = item.clone();
                    placed.setAmount(add);
                    storage[i] = placed;
                    remainingAmount -= add;
                }
            }

            if (remainingAmount > 0) {
                return false;
            }
        }
        return true;
    }
}
