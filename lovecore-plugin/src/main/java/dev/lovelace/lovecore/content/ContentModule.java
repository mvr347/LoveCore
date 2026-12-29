package dev.lovelace.lovecore.content;

import dev.lovelace.lovecore.api.LoveCore;
import dev.lovelace.lovecore.api.auth.AuthOracle;
import dev.lovelace.lovecore.api.auth.PlayerAuthenticatedEvent;
import dev.lovelace.lovecore.api.content.ContentLoadedEvent;
import dev.lovelace.lovecore.api.content.ContentService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * The content module: items and font images from {@code plugins/LoveCore/content/packs}, the resource pack built
 * from them and its delivery. Without ItemsAdder it serves them itself; with ItemsAdder installed (mode auto)
 * every question is passed on to ItemsAdder.
 */
public final class ContentModule implements ContentService, Listener, AutoCloseable {

    /** One consistent read of the content folder. */
    record Loaded(ContentSet set, Glyphs glyphs) {}

    /** The pack that players are offered. */
    record Pack(String url, String sha1, int items, int images, int size, List<String> problems) {}

    private static final UUID PACK_ID = UUID.nameUUIDFromBytes("lovecore:content".getBytes());

    private final JavaPlugin plugin;
    private final Path root;
    private final ItemFactory factory;
    private final ItemsAdderBridge itemsAdder;
    private final PackGuard guard;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "LoveCore-content");
        t.setDaemon(true);
        return t;
    });

    private volatile Loaded loaded = new Loaded(new ContentSet(), new Glyphs(Map.of()));
    private volatile Pack pack;
    private volatile YamlConfiguration config = new YamlConfiguration();
    private volatile PackHost host;

    public ContentModule(JavaPlugin plugin) {
        this.plugin = plugin;
        this.root = plugin.getDataFolder().toPath().resolve("content");
        this.factory = new ItemFactory(plugin);
        this.itemsAdder = new ItemsAdderBridge(plugin.getLogger());
        this.guard = new PackGuard(plugin, this);
    }

    /** Reads the definitions right away (the economy needs coins at once) and builds the pack in the background. */
    public void start() {
        try {
            Files.createDirectories(root.resolve("packs"));
            if (Files.notExists(root.resolve("config.yml"))) {
                plugin.saveResource("content/config.yml", false);
            }
            config = readConfig();
            loaded = read();
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "content: не удалось прочитать папку content", e);
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getPluginManager().registerEvents(guard, plugin);
        ContentSet set = loaded.set();
        plugin.getLogger().info("content: режим " + mode() + ", предметов " + set.items.size()
                + ", картинок " + set.images.size() + ".");
        worker.execute(() -> build(line -> plugin.getLogger().info("content: " + line)));
        // The other plugins are not enabled yet: tell them once the server is up.
        Bukkit.getScheduler().runTask(plugin, () -> Bukkit.getPluginManager().callEvent(new ContentLoadedEvent()));
    }

    /** Re-reads the folder and rebuilds the pack off the main thread. A failure keeps the previous content. */
    void reload(Consumer<String> report) {
        worker.execute(() -> {
            try {
                YamlConfiguration freshConfig = readConfig();
                Loaded fresh = read();
                config = freshConfig;
                loaded = fresh;
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "content: перезагрузка не удалась", e);
                reply(report, "перезагрузка не удалась, оставлено прежнее: " + e.getMessage());
                return;
            }
            reply(report, "прочитано: предметов " + loaded.set().items.size() + ", картинок " + loaded.set().images.size());
            onMain(() -> Bukkit.getPluginManager().callEvent(new ContentLoadedEvent()));
            build(report);
        });
    }

    /** Builds and publishes the pack without re-reading the definitions. */
    void zip(Consumer<String> report) {
        worker.execute(() -> build(report));
    }

    private YamlConfiguration readConfig() throws IOException {
        YamlConfiguration yml = new YamlConfiguration();
        Path file = root.resolve("config.yml");
        if (Files.exists(file)) {
            try {
                yml.loadFromString(Files.readString(file));
            } catch (org.bukkit.configuration.InvalidConfigurationException e) {
                throw new IOException("content/config.yml не читается: " + e.getMessage(), e);
            }
        }
        return yml;
    }

    private Loaded read() throws IOException {
        ContentSet set = ContentParser.load(root.resolve("packs"));
        Path memory = root.resolve("output").resolve("codepoints.yml");
        Map<String, Integer> remembered = new LinkedHashMap<>();
        if (Files.exists(memory)) {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(memory.toFile());
            for (Map<?, ?> entry : yml.getMapList("glyphs")) {
                if (entry.get("id") instanceof String id && entry.get("code") instanceof Integer code) {
                    remembered.put(id, code);
                }
            }
        }
        Glyphs glyphs = new Glyphs(remembered);
        glyphs.assign(set.images.keySet());
        if (!glyphs.codepoints().equals(remembered)) {
            // A list, not a map: image ids contain ':' and '.', which YAML sections would split.
            List<Map<String, Object>> entries = new ArrayList<>();
            glyphs.codepoints().forEach((id, code) -> entries.add(Map.of("id", id, "code", code)));
            YamlConfiguration yml = new YamlConfiguration();
            yml.set("glyphs", entries);
            write(memory, yml.saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return new Loaded(set, glyphs);
    }

    private static void write(Path file, byte[] data) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), ".write-", ".tmp");
        try {
            Files.write(temporary, data);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Runs on the worker thread. */
    private void build(Consumer<String> report) {
        Loaded current = loaded;
        if (current.set().items.isEmpty() && current.set().images.isEmpty()) {
            pack = null;
            reply(report, "в content/packs пусто, пак не собирается");
            current.set().problems.forEach(p -> reply(report, p));
            return;
        }
        try {
            PackBuilder.Result result = PackBuilder.build(current.set(), current.glyphs(),
                    config.getString("description", "LoveCore"));
            write(root.resolve("output").resolve("pack.zip"), result.zip());

            PackHost.Settings settings = PackHost.Settings.from(config);
            PackHost active = host;
            if (active == null || !active.settings().equals(settings)) {
                if (active != null) {
                    active.close();
                }
                active = new PackHost(settings);
                host = active;
            }
            boolean offer = mode() == Mode.OWN;
            String url = offer ? active.publish(result.zip(), result.sha1()) : null;
            Pack previous = pack;
            pack = new Pack(url, result.sha1(), result.items(), result.images(), result.zip().length, result.problems());
            result.problems().forEach(p -> reply(report, p));
            reply(report, "пак собран: " + result.items() + " предметов, " + result.images() + " картинок, "
                    + result.zip().length / 1024 + " КБ" + (url == null ? ", игрокам не отправляется" : ""));
            if (url != null) {
                boolean changed = previous == null || !previous.sha1().equals(result.sha1());
                onMain(() -> Bukkit.getOnlinePlayers().forEach(player -> offerAfterBuild(player, changed)));
            }
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "content: пак не собран", e);
            reply(report, "пак не собран, игрокам остаётся прежний: " + e.getMessage());
        }
    }

    private void reply(Consumer<String> report, String line) {
        onMain(() -> report.accept(line));
    }

    private void onMain(Runnable task) {
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    /** A new or first build: tell those who are already online. */
    private void offerAfterBuild(Player player, boolean changed) {
        boolean onUpdate = config.getBoolean("send.on-update", true);
        if (guard.gate().offeredAny(player.getUniqueId())) {
            // An update is not held: freezing everyone in the middle of a game would hurt more than it protects.
            if (onUpdate && changed) {
                send(player, false);
            }
        } else if ((onUpdate || config.getBoolean("send.on-join", true)) && readyFor(player)) {
            send(player, true);
        }
    }

    /** False while the pack is to wait for the login and the player has not logged in yet. */
    private boolean readyFor(Player player) {
        return !config.getBoolean("send.after-auth", false)
                || LoveCore.service(AuthOracle.class)
                        .map(oracle -> oracle.isAuthenticated(player.getUniqueId())).orElse(true);
    }

    /** The automatic offer, at most once per pack and connection. */
    private void offer(Player player) {
        Pack current = pack;
        if (player.isOnline() && current != null && config.getBoolean("send.on-join", true)
                && !guard.gate().offeredAlready(player.getUniqueId(), current.sha1()) && readyFor(player)) {
            send(player, true);
        }
    }

    /** Offers the current pack again, on request; false when there is nothing to offer. */
    boolean send(Player player) {
        return send(player, false);
    }

    /** With {@code hold} the player is protected until the pack is loaded (see {@link PackGuard}). */
    boolean send(Player player, boolean hold) {
        Pack current = pack;
        if (current == null || current.url() == null || mode() != Mode.OWN) {
            return false;
        }
        String prompt = config.getString("send.prompt", "");
        Component message = prompt == null || prompt.isBlank() ? null : MiniMessage.miniMessage().deserialize(prompt);
        boolean required = config.getBoolean("send.required", false) || guard.kicksOnDecline();
        guard.offered(player, current.sha1(), hold);
        player.setResourcePack(PACK_ID, current.url(), HexFormat.of().parseHex(current.sha1()), message, required);
        return true;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        offer(event.getPlayer());
    }

    @EventHandler
    public void onAuthenticated(PlayerAuthenticatedEvent event) {
        if (config.getBoolean("send.after-auth", false)) {
            // LoveAuth moves the player out of its lobby two ticks after the login.
            Bukkit.getScheduler().runTaskLater(plugin, () -> offer(event.player()), 5L);
        }
    }

    YamlConfiguration config() {
        return config;
    }

    static UUID packId() {
        return PACK_ID;
    }

    /** Copies one ItemsAdder contents folder into content/packs. Never overwrites an existing pack. */
    void importPack(String name, Consumer<String> report) {
        Path source = itemsAdderContents().resolve(name).normalize();
        Path target = root.resolve("packs").resolve(name).normalize();
        worker.execute(() -> {
            if (!source.startsWith(itemsAdderContents()) || !Files.isDirectory(source)) {
                reply(report, "нет папки ItemsAdder/contents/" + name);
                return;
            }
            if (Files.exists(target)) {
                reply(report, "пак " + name + " уже есть в content/packs, не трогаю");
                return;
            }
            try {
                Files.walkFileTree(source, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                        Path copy = target.resolve(source.relativize(file).toString());
                        Files.createDirectories(copy.getParent());
                        Files.copy(file, copy);
                        return FileVisitResult.CONTINUE;
                    }
                });
                reply(report, "пак " + name + " скопирован, выполни /lovepack reload");
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "content: импорт не удался", e);
                reply(report, "импорт не удался: " + e.getMessage());
            }
        });
    }

    private Path itemsAdderContents() {
        return plugin.getDataFolder().toPath().toAbsolutePath().getParent()
                .resolve("ItemsAdder").resolve("contents").normalize();
    }

    List<String> importable() {
        Path contents = itemsAdderContents();
        if (!Files.isDirectory(contents)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(contents)) {
            return stream.filter(Files::isDirectory).map(p -> p.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    Loaded loaded() {
        return loaded;
    }

    Pack pack() {
        return pack;
    }

    @Override
    public Mode mode() {
        return switch (config.getString("mode", "auto").toLowerCase(java.util.Locale.ROOT)) {
            case "own" -> Mode.OWN;
            case "itemsadder" -> Mode.ITEMSADDER;
            default -> Bukkit.getPluginManager().getPlugin("ItemsAdder") != null ? Mode.ITEMSADDER : Mode.OWN;
        };
    }

    @Override
    public Set<String> itemIds() {
        return mode() == Mode.ITEMSADDER ? itemsAdder.ids() : new LinkedHashSet<>(loaded.set().items.keySet());
    }

    @Override
    public Optional<ItemStack> item(String id) {
        if (mode() == Mode.ITEMSADDER) {
            return Optional.ofNullable(itemsAdder.item(id));
        }
        ItemDef def = loaded.set().item(id);
        return def == null ? Optional.empty() : Optional.of(factory.create(def));
    }

    @Override
    public Optional<String> itemId(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return Optional.empty();
        }
        return Optional.ofNullable(mode() == Mode.ITEMSADDER ? itemsAdder.itemId(stack) : factory.idOf(stack));
    }

    /** The bare glyph of an image or offset name, or null. */
    String glyph(String name) {
        if (mode() == Mode.ITEMSADDER) {
            return itemsAdder.glyph(name);
        }
        Loaded current = loaded;
        return current.glyphs().raw(name, n -> {
            ImageDef image = current.set().image(n);
            return image == null ? null : image.id();
        });
    }

    @Override
    public String images(String miniMessage) {
        return Glyphs.replace(miniMessage, (name, before) -> {
            String glyph = glyph(name);
            return glyph == null ? null : "<white>" + glyph + "</white>";
        });
    }

    @Override
    public String imagesLegacy(String legacy) {
        return Glyphs.replace(legacy, (name, before) -> {
            String glyph = glyph(name);
            if (glyph == null) {
                return null;
            }
            String color = Glyphs.activeColor(before);
            return "§f" + glyph + (color.isEmpty() ? "§r" : color);
        });
    }

    @Override
    public void close() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(5, TimeUnit.SECONDS)) {
                worker.shutdownNow();
            }
        } catch (InterruptedException e) {
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        }
        PackHost active = host;
        if (active != null) {
            active.close();
        }
    }
}
