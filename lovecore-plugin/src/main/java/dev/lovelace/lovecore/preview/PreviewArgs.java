package dev.lovelace.lovecore.preview;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Pure argument handling of {@code /menutest}. */
public final class PreviewArgs {

    private PreviewArgs() {
    }

    /** The states after {@code <plugin> <menu>}, lower-cased, without duplicates. */
    public static Set<String> states(String[] args) {
        Set<String> out = new LinkedHashSet<>();
        for (int i = 2; i < args.length; i++) {
            if (!args[i].isBlank()) out.add(args[i].toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /** States the menu does not support; a typo is refused rather than silently ignored. */
    public static List<String> unknown(Set<String> asked, List<String> supported) {
        List<String> out = new ArrayList<>(asked);
        out.removeAll(supported);
        return out;
    }

    /** Tab completion: options starting with what is typed, minus the ones already used. */
    public static List<String> complete(Iterable<String> options, String typed, Set<String> used) {
        String prefix = typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String option : options) {
            String lower = option.toLowerCase(Locale.ROOT);
            if (lower.startsWith(prefix) && !used.contains(lower)) out.add(option);
        }
        return out;
    }
}
