package org.Cry_Legende.sHDuels;

import org.Cry_Legende.socle.Dons;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * Les pages d'inventaire d'un joueur (SHInventoryPages). Cette interface ne cite aucune de ses classes : sans lui, {@link LienPages}
 * n'est jamais chargée et personne n'a d'autre page.
 */
interface Pages {

    /** Vrai si l'inventaire porté est bien celui du joueur : pages chargées, aucun autre plugin ne le garde. */
    boolean libres(Player joueur);

    /** Fige les pages : ni sélecteur, ni touches, ni /pages. */
    void bloquer(Player joueur);

    void debloquer(Player joueur);

    /** Donne des objets : inventaire porté, puis autres pages, puis posés sur le joueur comme le reste d'un /give. */
    void donner(Player joueur, List<ItemStack> objets);

    Pages AUCUNE = new Pages() {
        @Override
        public boolean libres(Player joueur) {
            return true;
        }

        @Override
        public void bloquer(Player joueur) {
        }

        @Override
        public void debloquer(Player joueur) {
        }

        @Override
        public void donner(Player joueur, List<ItemStack> objets) {
            Dons.donner(joueur, objets);
        }
    };
}
