package org.Cry_Legende.sHDuels;

import org.Cry_Legende.sHDuels.network.DuelNetwork;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.json.JSONComponentSerializer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class CommandDuel implements CommandExecutor {

    private final SHDuels plugin;
    private final DuelManager duelManager;
    /**
     * Invitation envoyée : le joueur invité. Classe et non record : deux invitations au même joueur restent deux objets
     * distincts (comparés par identité), l'expiration de la première ne retire pas la seconde.
     */
    private static final class Invitation {
        private final UUID invited;

        private Invitation(UUID invited) {
            this.invited = invited;
        }

        private UUID invited() {
            return invited;
        }
    }

    private final Map<UUID, Invitation> duelInvitations = new ConcurrentHashMap<>(); // Clé = Joueur invitant

    public CommandDuel(SHDuels plugin, DuelManager duelManager) {
        this.plugin = plugin;
        this.duelManager = duelManager; // Utilisez l'instance passée
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(plugin.getMessages().getString("command-player-only"));
            return true;
        }

        Player player = (Player) sender;

        if (args.length == 0) {
            player.sendMessage(plugin.getMessages().getString("duel-usage"));
            return true;
        }

        if (args[0].equalsIgnoreCase("admin")) {
            handleAdminCommands(player, args);
        } else {
            handleDuelCommands(player, args);
        }

        return true;
    }

    /** Forme historique /duel admin <sous-commande> : mêmes droits et même effet que /shduels. */
    private void handleAdminCommands(Player player, String[] args) {
        plugin.admin().run(player, java.util.Arrays.copyOfRange(args, 1, args.length));
    }

    private void handleDuelCommands(Player player, String[] args) {
        DuelNetwork network = plugin.network();
        if (network != null) {
            // L'arène est dans un monde que ce serveur ne fait que copier : le duel se joue sur le serveur qui l'héberge.
            // arena.pos1 est une position enregistrée (world_key) : le nom du monde se lit sur la position chargée
            Location arena = plugin.getConfig().getLocation("arena.pos1");
            String arenaHost = network.hostOf(arena != null && arena.getWorld() != null ? arena.getWorld().getName() : null);
            if (arenaHost != null) {
                player.sendMessage(plugin.getMessages().getString("duel-arena-elsewhere", "").replace("{server}", arenaHost));
                return;
            }
        }

        Player targetPlayer = Bukkit.getPlayer(args[0]);

        if (targetPlayer == null || !targetPlayer.isOnline()) {
            if (network != null && network.serverOf(args[0]) != null) {
                player.sendMessage(plugin.getMessages().getString("duel-other-server", "").replace("{player}", args[0]));
                return;
            }
            player.sendMessage(plugin.getMessages().getString("player-not-found"));
            return;
        }

        if (targetPlayer == player) {
            player.sendMessage(plugin.getMessages().getString("duel-self"));
            return;
        }

        // Vérification si la commande est une acceptation de duel
        Invitation received = duelInvitations.get(targetPlayer.getUniqueId());
        if (received != null && received.invited().equals(player.getUniqueId())) {
            // Début du duel
            duelManager.startDuel(player, targetPlayer);
            duelInvitations.remove(targetPlayer.getUniqueId());
            return;
        }

        // Vérifier si le joueur a déjà envoyé une invitation
        if (duelInvitations.containsKey(player.getUniqueId())) {
            player.sendMessage(plugin.getMessages().getString("duel-already-sent"));
            return;
        }

        // Envoi d'une invitation de duel
        Invitation sent = new Invitation(targetPlayer.getUniqueId());
        duelInvitations.put(player.getUniqueId(), sent);

        player.sendMessage(plugin.getMessages().getString("duel-sent").replace("{player}", targetPlayer.getName()));
        String jsonString = plugin.getMessages().getString("duel-received").replace("{player}", player.getName());
        targetPlayer.sendMessage(parseJsonMessage(jsonString));
        // Appel : seul le joueur invité l'entend
        Son inviteSound = duelManager.son("invite-sound", "BLOCK_NOTE_BLOCK_PLING 0.6 1.5", 0.6f, 1.5f);
        if (inviteSound != null) {
            inviteSound.jouer(targetPlayer);
        }

        // Expiration de l'invitation de duel après un délai défini
        new BukkitRunnable() {
            @Override
            public void run() {
                // remove(clé, valeur) : seule cette invitation expire, pas une plus récente du même joueur
                if (duelInvitations.remove(player.getUniqueId(), sent)) {
                    player.sendMessage(plugin.getMessages().getString("duel-expired"));
                }
            }
        }.runTaskLater(plugin, plugin.getConfig().getLong("duel-invitation-expiry") * 20L);
    }


    /** Texte de duel-received : du JSON de texte (avec clic), comme il est écrit dans messages.yml. */
    private Component parseJsonMessage(String jsonString) {
        return JSONComponentSerializer.json().deserialize(jsonString);
    }
}
