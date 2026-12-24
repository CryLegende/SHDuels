package org.Cry_Legende.sHDuels;

import org.Cry_Legende.sHInventoryPages.api.ISHInventoryPagesAPI;
import org.Cry_Legende.socle.Dons;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * Pont vers SHInventoryPages, chargé seulement s'il est installé. L'API est relue à chaque appel : SHInventoryPages remplace
 * son instance quand il est rechargé.
 */
final class LienPages implements Pages {

    private static final String BLOCAGE = "shduels_equipement_prete";

    private LienPages() {
    }

    /** Point d'entrée : la classe n'est résolue qu'à cet appel, donc jamais sans SHInventoryPages. */
    static Pages ouvrir() {
        if (api() == null) {
            throw new IllegalStateException("API de SHInventoryPages absente du ServicesManager");
        }
        return new LienPages();
    }

    private static ISHInventoryPagesAPI api() {
        return Bukkit.getServicesManager().load(ISHInventoryPagesAPI.class);
    }

    @Override
    public boolean libres(Player joueur) {
        ISHInventoryPagesAPI api = api();
        return api == null || api.isLoaded(joueur) && !api.isPageSwitchingApiBlocked(joueur);
    }

    @Override
    public void bloquer(Player joueur) {
        ISHInventoryPagesAPI api = api();
        if (api != null) {
            api.blockPageSwitching(joueur, BLOCAGE);
        }
    }

    @Override
    public void debloquer(Player joueur) {
        ISHInventoryPagesAPI api = api();
        if (api != null) {
            api.unblockPageSwitching(joueur, BLOCAGE);
        }
    }

    @Override
    public void donner(Player joueur, List<ItemStack> objets) {
        ISHInventoryPagesAPI api = api();
        if (api == null || !api.isLoaded(joueur)) {
            Dons.donner(joueur, objets);
            return;
        }
        api.addItems(joueur, objets.toArray(ItemStack[]::new)).values().forEach(reste -> Dons.poser(joueur, reste));
    }
}
