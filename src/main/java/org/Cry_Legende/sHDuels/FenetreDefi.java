package org.Cry_Legende.sHDuels;

import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.DialogBlindness;
import org.Cry_Legende.socle.ViaSupport;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Avec quel équipement se battre : une fenêtre native (un bouton « chacun le sien », un par équipement prêté), ou des lignes
 * cliquables dans le chat pour un client trop ancien. Un clic ne vaut que pour la dernière fenêtre ouverte, et une fois.
 */
final class FenetreDefi implements Listener {

    private static final String CLIC = "defi/";
    private static final int LARGEUR = 300;
    private static final int LARGEUR_BOUTON = 220;

    /** Fenêtre montrée à un joueur : le jeton de ses boutons et celui qu'il défie. */
    private record Attente(String jeton, String cible) {
    }

    /** Ce que lance un choix : le joueur, le pseudo de celui qu'il défie, l'équipement. Sur le fil principal. */
    interface Choix {
        void choisir(Player joueur, String cible, String equipement);
    }

    private final SHDuels plugin;
    private final DialogBlindness aveuglement;
    private final Choix choix;
    private final Map<UUID, Attente> attentes = new ConcurrentHashMap<>();

    FenetreDefi(SHDuels plugin, DialogBlindness aveuglement, Choix choix) {
        this.plugin = plugin;
        this.aveuglement = aveuglement;
        this.choix = choix;
    }

    void ouvrir(Player joueur, String cible) {
        if (fenetres(joueur)) {
            fenetre(joueur, cible);
        } else {
            lignes(joueur, cible);
        }
    }

    private boolean fenetres(Player joueur) {
        if (!plugin.getConfig().getBoolean("dialogues.actif", true)) {
            return false;
        }
        int protocole = ViaSupport.protocol(joueur);
        return protocole == 0 || protocole >= plugin.getConfig().getInt("dialogues.protocole-min", 771);
    }

    private void fenetre(Player joueur, String cible) {
        String jeton = UUID.randomUUID().toString().replace("-", "");
        attentes.put(joueur.getUniqueId(), new Attente(jeton, cible));
        List<DialogBody> corps = new ArrayList<>();
        for (String paragraphe : plugin.texte("fenetre.texte").replace("{player}", cible).split("\n\n")) {
            corps.add(DialogBody.plainMessage(Couleurs.composant(paragraphe), LARGEUR));
        }
        List<ActionButton> boutons = new ArrayList<>();
        boutons.add(bouton(plugin.texte("fenetre.mien"), Couleurs.composant(plugin.texte("fenetre.mien-aide")), jeton, Defis.MIEN));
        for (Equipement e : plugin.equipements().values()) {
            boutons.add(bouton(plugin.texte("fenetre.prete").replace("{nom}", e.nom()), aide(e), jeton, e.id()));
        }
        ActionButton annuler = ActionButton.builder(Couleurs.composant(plugin.texte("fenetre.annuler"))).width(LARGEUR_BOUTON)
            .action(DialogBlindness.closeAction()).build();
        DialogBase base = DialogBlindness.stayOpen(DialogBase.builder(Component.empty())).canCloseWithEscape(true).body(corps).build();
        aveuglement.show(joueur, Dialog.create(f -> f.empty().base(base).type(DialogType.multiAction(boutons, annuler, 1))));
    }

    private static ActionButton bouton(String texte, Component aide, String jeton, String equipement) {
        return ActionButton.builder(Couleurs.composant(texte)).tooltip(aide).width(LARGEUR_BOUTON)
            .action(DialogAction.customClick(Key.key("shduels", CLIC + jeton + "/" + equipement), null)).build();
    }

    /** Contenu de l'équipement, au survol. */
    private Component aide(Equipement equipement) {
        Component texte = Couleurs.composant(plugin.texte("fenetre.prete-aide"));
        for (Component ligne : equipement.contenu()) {
            texte = texte.append(Component.newline()).append(Couleurs.composant(plugin.texte("fenetre.prete-ligne"))).append(ligne);
        }
        return texte;
    }

    private void lignes(Player joueur, String cible) {
        joueur.sendMessage(Couleurs.composant(plugin.texte("choix-chat.titre").replace("{player}", cible)));
        ligne(joueur, plugin.texte("fenetre.mien"), Couleurs.composant(plugin.texte("fenetre.mien-aide")), cible, Defis.MIEN);
        for (Equipement e : plugin.equipements().values()) {
            ligne(joueur, plugin.texte("fenetre.prete").replace("{nom}", e.nom()), aide(e), cible, e.id());
        }
    }

    private void ligne(Player joueur, String texte, Component aide, String cible, String equipement) {
        joueur.sendMessage(Couleurs.composant(plugin.texte("choix-chat.ligne").replace("{choix}", texte))
            .hoverEvent(aide).clickEvent(ClickEvent.runCommand("/duel " + cible + " " + equipement)));
    }

    @EventHandler
    public void clic(PlayerCustomClickEvent evenement) {
        Key cle = evenement.getIdentifier();
        if (!cle.namespace().equals("shduels") || !cle.value().startsWith(CLIC)
            || !(evenement.getCommonConnection() instanceof PlayerGameConnection connexion)) {
            return;
        }
        Player joueur = connexion.getPlayer();
        Attente attente = attentes.get(joueur.getUniqueId());
        if (attente == null || !cle.value().startsWith(CLIC + attente.jeton() + "/") || !attentes.remove(joueur.getUniqueId(), attente)) {
            return;
        }
        String equipement = cle.value().substring((CLIC + attente.jeton() + "/").length());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (joueur.isConnected()) {
                choix.choisir(joueur, attente.cible(), equipement);
            }
        });
    }

    @EventHandler
    public void depart(PlayerQuitEvent evenement) {
        attentes.remove(evenement.getPlayer().getUniqueId());
    }
}
