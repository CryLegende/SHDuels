package org.Cry_Legende.sHDuels;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.potion.PotionEffect;

import java.util.UUID;

/** Un joueur déconnecté en plein duel est replacé à sa position d'avant-duel quand il revient. */
public class PlayerJoinListener implements Listener {

    private final SHDuels plugin;

    public PlayerJoinListener(SHDuels plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID playerUUID = player.getUniqueId();

        // Position d'avant-duel gardée dans temp_data.yml (rien si le joueur n'a pas quitté en plein duel)
        Location originalLocation = plugin.savedLocation(playerUUID);
        if (originalLocation == null) {
            return;
        }
        plugin.getLogger().info("Données de duel trouvées pour " + player.getName() + " à la reconnexion. Restauration en cours...");
        // Différer la téléportation pour s'assurer que le joueur est pleinement chargé
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) { // Double-vérifier que le joueur est toujours en ligne
                player.teleport(originalLocation);
                // Restaurer d'autres états si nécessaire (vie, faim, effets)
                player.setHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
                player.setFoodLevel(20);
                player.setFireTicks(0);
                for (PotionEffect effect : player.getActivePotionEffects()) {
                    player.removePotionEffect(effect.getType()); // Nettoyer tous les effets
                }
                player.setWalkSpeed(0.2f); // Vitesse normale
                player.setInvulnerable(false); // S'assurer qu'il n'est pas invulnérable

                plugin.getLogger().info(player.getName() + " restauré à sa position d'avant-duel.");
            }
            // Supprimer les données du joueur de temp_data.yml après restauration
            plugin.forgetLocation(playerUUID);
        }, 20L); // Délai de 1 seconde (20 ticks)
    }
}
