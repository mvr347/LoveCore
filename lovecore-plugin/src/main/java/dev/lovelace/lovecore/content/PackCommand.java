package dev.lovelace.lovecore.content;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /lovepack: give, menu, images, zip, reload, send, status, import. */
public final class PackCommand implements TabExecutor {

    static final String ADMIN = "lovecore.content.admin";
    static final String GIVE = "lovecore.content.give";
    static final String MENU = "lovecore.content.menu";

    private final ContentModule module;
    private final ContentMenu menu;

    public PackCommand(ContentModule module, ContentMenu menu) {
        this.module = module;
        this.menu = menu;
    }

    static void say(CommandSender to, String text) {
        to.sendMessage(Component.text("[LovePack] " + text, NamedTextColor.GRAY));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "give" -> give(sender, args);
            case "menu", "images" -> {
                if (!(sender instanceof Player player)) {
                    say(sender, "только для игрока");
                } else if (allowed(sender, MENU)) {
                    menu.open(player, sub.equals("menu") ? ContentMenu.Tab.ITEMS : ContentMenu.Tab.IMAGES, 0);
                }
            }
            case "zip" -> {
                if (allowed(sender, ADMIN)) {
                    module.zip(line -> say(sender, line));
                }
            }
            case "reload" -> {
                if (allowed(sender, ADMIN)) {
                    module.reload(line -> say(sender, line));
                }
            }
            case "send" -> send(sender, args);
            case "status" -> {
                if (allowed(sender, ADMIN)) {
                    status(sender);
                }
            }
            case "import" -> {
                if (!allowed(sender, ADMIN)) {
                    return true;
                }
                if (args.length < 2) {
                    say(sender, "/lovepack import <namespace>, есть: " + String.join(", ", module.importable()));
                } else {
                    module.importPack(args[1], line -> say(sender, line));
                }
            }
            default -> say(sender, "/lovepack give|menu|images|zip|reload|send|status|import");
        }
        return true;
    }

    private static boolean allowed(CommandSender sender, String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }
        say(sender, "нет права " + permission);
        return false;
    }

    private void give(CommandSender sender, String[] args) {
        if (!allowed(sender, GIVE)) {
            return;
        }
        if (args.length < 3) {
            say(sender, "/lovepack give <игрок> <предмет> [количество]");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            say(sender, "игрок не в сети: " + args[1]);
            return;
        }
        int amount = 1;
        if (args.length > 3) {
            try {
                amount = Math.clamp(Integer.parseInt(args[3]), 1, 2304);
            } catch (NumberFormatException e) {
                say(sender, "не число: " + args[3]);
                return;
            }
        }
        ItemStack item = module.item(args[2]).orElse(null);
        if (item == null) {
            say(sender, "нет предмета " + args[2]);
            return;
        }
        give(target, item, amount);
        say(sender, "выдано " + args[2] + " x" + amount + " игроку " + target.getName());
    }

    /** Splits into stacks and drops what does not fit. */
    static void give(Player target, ItemStack template, int amount) {
        for (int left = amount; left > 0; ) {
            ItemStack stack = template.clone();
            stack.setAmount(Math.min(left, stack.getMaxStackSize()));
            left -= stack.getAmount();
            for (ItemStack extra : target.getInventory().addItem(stack).values()) {
                target.getWorld().dropItemNaturally(target.getLocation(), extra);
            }
        }
    }

    private void send(CommandSender sender, String[] args) {
        Player target;
        if (args.length > 1) {
            if (!allowed(sender, ADMIN)) {
                return;
            }
            target = Bukkit.getPlayerExact(args[1]);
        } else {
            target = sender instanceof Player player ? player : null;
        }
        if (target == null) {
            say(sender, "/lovepack send [игрок]");
        } else if (!module.send(target)) {
            say(sender, "пак сейчас не раздаётся (см. /lovepack status)");
        }
    }

    private void status(CommandSender sender) {
        ContentSet set = module.loaded().set();
        say(sender, "режим " + module.mode() + ", предметов " + set.items.size() + ", картинок " + set.images.size());
        ContentModule.Pack pack = module.pack();
        if (pack == null) {
            say(sender, "пак не собран");
            set.problems.forEach(p -> say(sender, p));
            return;
        }
        say(sender, "пак " + pack.size() / 1024 + " КБ, sha1 " + pack.sha1()
                + (pack.url() == null ? ", не раздаётся" : ", ссылка " + pack.url()));
        pack.problems().forEach(p -> say(sender, p));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.add("send");
            if (sender.hasPermission(GIVE)) {
                options.add("give");
            }
            if (sender.hasPermission(MENU)) {
                options.addAll(List.of("menu", "images"));
            }
            if (sender.hasPermission(ADMIN)) {
                options.addAll(List.of("zip", "reload", "status", "import"));
            }
        } else if (args[0].equalsIgnoreCase("give") && sender.hasPermission(GIVE)) {
            if (args.length == 2) {
                return null; // player names
            }
            if (args.length == 3) {
                options.addAll(module.itemIds());
            }
        } else if (args[0].equalsIgnoreCase("import") && args.length == 2 && sender.hasPermission(ADMIN)) {
            options.addAll(module.importable());
        } else if (args[0].equalsIgnoreCase("send") && args.length == 2 && sender.hasPermission(ADMIN)) {
            return null;
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).contains(typed)).limit(200).toList();
    }
}
