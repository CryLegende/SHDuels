package org.Cry_Legende.sHDuels;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** /duel (voir {@link Defis}) et la forme /duel admin &lt;sous-commande&gt;, qui vaut /shduels. */
public class CommandDuel implements TabExecutor {

    private final SHDuels plugin;
    private final Defis defis;

    CommandDuel(SHDuels plugin, Defis defis) {
        this.plugin = plugin;
        this.defis = defis;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.texte("command-player-only"));
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("admin")) {
            plugin.admin().run(player, Arrays.copyOfRange(args, 1, args.length));
        } else {
            defis.commande(player, args);
        }
        return true;
    }

    /** Pseudos des joueurs connectés, puis l'équipement du duel. */
    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return null;
        }
        List<String> choix = new ArrayList<>();
        if (args.length == 2 && !plugin.equipements().isEmpty()) {
            choix.add(Defis.MIEN);
            choix.addAll(plugin.equipements().keySet());
            choix.removeIf(c -> !c.startsWith(args[1].toLowerCase(Locale.ROOT)));
        }
        return choix;
    }
}
