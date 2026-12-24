package org.Cry_Legende.sHDuels;

import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.UUID;

/** Un joueur déconnecté en plein duel retrouve son inventaire et sa position d'avant-duel quand il revient. */
public class PlayerJoinListener implements Listener {

    private final SHDuels plugin;
    private final DuelManager duels;
    private final Vestiaire vestiaire;
    private final Positions positions;

    PlayerJoinListener(SHDuels plugin, DuelManager duels, Vestiaire vestiaire, Positions positions) {
        this.plugin = plugin;
        this.duels = duels;
        this.vestiaire = vestiaire;
        this.positions = positions;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID playerUUID = player.getUniqueId();

        // Tout de suite : SHInventoryPages lit l'inventaire porté quand il a chargé les pages, au tick suivant au plus tôt
        boolean interrupted = vestiaire.verifier(player);

        // Position d'avant-duel gardée dans temp_data.yml (rien si le joueur n'a pas quitté en plein duel)
        DuelManager.PlayerData avant = positions.de(playerUUID);
        if (avant == null && !interrupted) {
            return;
        }
        plugin.getLogger().info("Données de duel trouvées pour " + player.getName() + " à la reconnexion. Restauration en cours...");
        // Différer la téléportation pour s'assurer que le joueur est pleinement chargé
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isConnected()) {
                return; // Reparti : sa position l'attend encore
            }
            if (avant != null) {
                duels.ramener(player, avant);
            }
            // Potions d'avant-duel rendues ; un effet sans fin appartient au plugin qui l'a posé
            DuelManager.retirerEffets(player, false);
            if (avant != null) {
                DuelManager.rendreEffets(player, avant);
            }
            player.setHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
            player.setFoodLevel(20);
            player.setFireTicks(0);
            // Serveur coupé net pendant le compte à rebours : le joueur a pu être enregistré cloué sur place et invulnérable
            player.setWalkSpeed(DuelManager.VITESSE_NORMALE);
            player.setInvulnerable(false);

            plugin.getLogger().info(player.getName() + (avant != null ? " restauré à sa position d'avant-duel." : " remis en état après son duel."));
            positions.oublier(playerUUID);
        }, 20L); // Délai de 1 seconde (20 ticks)
    }
}
