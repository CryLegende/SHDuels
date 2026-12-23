package org.Cry_Legende.sHDuels;

import java.util.List;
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
        Player targetPlayer = Bukkit.getPlayer(args[0]);

        if (targetPlayer == null || !targetPlayer.isOnline()) {
            player.sendMessage(plugin.getMessages().getString("player-not-found"));
            return;
        }

        if (targetPlayer == player) {
            player.sendMessage(plugin.getMessages().getString("duel-self"));
            return;
        }

        // Au défi comme à l'acceptation : ni l'un ni l'autre ne doit être refusé
        if (refuse(player, targetPlayer)) {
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


    /** Vrai si l'un des deux ne peut pas se battre en duel maintenant ; les deux en sont alors prévenus. */
    private boolean refuse(Player auteur, Player autre) {
        for (Player concerne : List.of(auteur, autre)) {
            String cle = concerne.isDead() ? "refus-mort"
                : Refus.cle(plugin.getConfig().getMapList("refus"), p -> Refus.valeur(concerne, p));
            if (cle == null) {
                continue;
            }
            String message = plugin.getMessages().getString(cle, "").replace("{player}", concerne.getName());
            if (!message.isEmpty()) {
                auteur.sendMessage(message);
                autre.sendMessage(message);
            }
            Son son = duelManager.son("refus-sound", "ENTITY_VILLAGER_NO 0.6 1", 0.6f, 1.0f);
            if (son != null) {
                son.jouer(auteur);
            }
            return true;
        }
        return false;
    }

    /** Texte de duel-received : du JSON de texte (avec clic), comme il est écrit dans messages.yml. */
    private Component parseJsonMessage(String jsonString) {
        return JSONComponentSerializer.json().deserialize(jsonString);
    }
}
