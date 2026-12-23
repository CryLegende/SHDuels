package org.Cry_Legende.sHDuels;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.List;

/**
 * Ce qui garde les objets d'un duel à leur place. Rien ne se jette pendant un duel, quel que soit l'équipement. Un équipement prêté
 * ne se range, ne se pose, ne s'échange et ne se transforme pas ; ses flèches ne se ramassent pas ; un objet prêté vu hors d'un duel
 * est effacé. Priorité LOWEST : décidé avant les autres plugins.
 */
final class EcoutePret implements Listener {

    private final SHDuels plugin;
    private final DuelManager duels;
    private final Vestiaire vestiaire;
    private final Pages pages;

    EcoutePret(SHDuels plugin, DuelManager duels, Vestiaire vestiaire, Pages pages) {
        this.plugin = plugin;
        this.duels = duels;
        this.vestiaire = vestiaire;
        this.pages = pages;
    }

    private boolean prete(Entity entite) {
        return entite instanceof Player joueur && vestiaire.porte(joueur);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void jeter(PlayerDropItemEvent event) {
        Player joueur = event.getPlayer();
        if (vestiaire.garder(joueur, event.getItemDrop())) {
            event.setCancelled(true);
            return;
        }
        if (!duels.seBat(joueur)) {
            return;
        }
        event.setCancelled(true);
        // Un jet annulé retourne dans l'inventaire ; quand il n'y tient plus (objet tenu à la souris), le jeu l'effacerait
        ItemStack objet = event.getItemDrop().getItemStack();
        if (!tient(joueur.getInventory(), objet)) {
            ItemStack garde = objet.clone();
            event.getItemDrop().setItemStack(ItemStack.empty());
            if (!vestiaire.estPrete(garde)) {
                pages.donner(joueur, List.of(garde));
            }
        }
    }

    private static boolean tient(PlayerInventory inventaire, ItemStack objet) {
        int place = 0;
        for (ItemStack o : inventaire.getStorageContents()) {
            if (Equipement.vide(o)) {
                return true;
            }
            if (o.isSimilar(objet)) {
                place += Math.max(0, o.getMaxStackSize() - o.getAmount());
            }
        }
        return place >= objet.getAmount();
    }

    /** Coffre de l'End, établi, menu, échange accepté par l'autre : rien ne s'ouvre avec un équipement prêté. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void ouvrir(InventoryOpenEvent event) {
        if (prete(event.getPlayer())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(plugin.texte("pret.menu-refuse"));
        }
    }

    /** L'objet tenu sert (manger, tirer), jamais le bloc visé : ni pot, ni support, ni établi. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void bloc(PlayerInteractEvent event) {
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && prete(event.getPlayer())) {
            event.setUseInteractedBlock(Event.Result.DENY);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void entite(PlayerInteractEntityEvent event) {
        if (prete(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void entite(PlayerInteractAtEntityEvent event) {
        if (prete(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void support(PlayerArmorStandManipulateEvent event) {
        if (prete(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void poser(BlockPlaceEvent event) {
        if (prete(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void accrocher(HangingPlaceEvent event) {
        if (event.getPlayer() != null && prete(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    /** Le résultat d'une fabrication ne porterait plus la marque. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void fabriquer(PrepareItemCraftEvent event) {
        for (ItemStack o : event.getInventory().getMatrix()) {
            if (vestiaire.estPrete(o)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void tirer(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof AbstractArrow fleche && !(fleche instanceof Trident)
            && fleche.getShooter() instanceof Player joueur && vestiaire.porte(joueur)) {
            fleche.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        }
    }

    /**
     * Objet prêté dans une case : il ne valide aucun progrès (« obtenir une épée en diamant »), et s'il est hors d'un duel
     * (sauvegarde du duel rendue par le staff), il disparaît.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void caseChangee(PlayerInventorySlotChangeEvent event) {
        if (!vestiaire.estPrete(event.getNewItemStack())) {
            return;
        }
        event.setShouldTriggerAdvancements(false);
        Player joueur = event.getPlayer();
        if (!vestiaire.porte(joueur) && vestiaire.estPrete(joueur.getInventory().getItem(event.getSlot()))) {
            joueur.getInventory().setItem(event.getSlot(), null);
        }
    }
}
