package org.Cry_Legende.sHDuels;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

/**
 * %shduels_defis_par% : ceux dont le joueur a un défi encore valable, « ;Tom;tom; » (vide sans défi), pour qu'une fenêtre ne
 * propose pas d'accepter un défi expiré. Seule classe qui touche à PlaceholderAPI : sans lui elle n'est jamais chargée.
 */
final class Variables extends PlaceholderExpansion {

    private final SHDuels plugin;

    Variables(SHDuels plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "shduels";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Cry_Legende";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer joueur, @NotNull String params) {
        return joueur != null && params.equalsIgnoreCase("defis_par") ? plugin.defis().recusDe(joueur.getUniqueId()) : null;
    }
}
