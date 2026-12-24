package org.Cry_Legende.sHDuels;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.json.JSONComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.Cry_Legende.sHDuels.FileDuels.Rencontre;
import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.DialogBlindness;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Les défis entre joueurs : envoyés, acceptés, en attente de l'arène, et la revanche proposée après un duel. Sur le fil principal
 * (commandes, départs, tâches).
 */
final class Defis implements Listener {

    /** Équipement d'un duel où chacun garde le sien ; tout autre nom est un modèle de config.yml. */
    static final String MIEN = "mien";
    static final String REVANCHE = "revanche";

    /**
     * Invitation envoyée. Classe et non record : deux invitations au même joueur restent deux objets distincts (comparés par
     * identité), l'expiration de la première ne retire pas la seconde.
     */
    static final class Invitation {
        private final UUID invite;
        private final String equipement;

        Invitation(UUID invite, String equipement) {
            this.invite = invite;
            this.equipement = equipement;
        }
    }

    /** Revanche possible contre le dernier adversaire, avec le même équipement, jusqu'à {@code fin} (System.nanoTime). */
    private record Revanche(UUID adversaire, String equipement, long fin) {
    }

    private final SHDuels plugin;
    private final DuelManager duels;
    private final FenetreDefi fenetre;
    private final Map<UUID, Invitation> invitations = new ConcurrentHashMap<>(); // Clé = joueur qui invite
    private final Map<UUID, Revanche> revanches = new ConcurrentHashMap<>();
    private final FileDuels file = new FileDuels();
    /** Prochain duel, annoncé aux deux joueurs : l'arène leur est réservée pendant ces quelques secondes. */
    private volatile Rencontre annonce;
    private volatile BukkitTask departAnnonce;

    Defis(SHDuels plugin, DuelManager duels, DialogBlindness aveuglement) {
        this.plugin = plugin;
        this.duels = duels;
        this.fenetre = new FenetreDefi(plugin, aveuglement, this::choisi);
        Bukkit.getPluginManager().registerEvents(fenetre, plugin);
    }

    // ------------------------------------------------------------------ commande

    /** /duel : quitte la file ; /duel &lt;joueur&gt; [équipement] : défie, ou accepte son défi. */
    void commande(Player joueur, String[] args) {
        if (args.length == 0) {
            if (!quitterFile(joueur)) {
                joueur.sendMessage(plugin.texte("duel-usage"));
            }
            return;
        }
        if (args[0].equalsIgnoreCase(REVANCHE) && Bukkit.getPlayerExact(args[0]) == null) {
            revanche(joueur);
            return;
        }
        defier(joueur, Bukkit.getPlayer(args[0]), args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : null);
    }

    /** Réponse à la fenêtre : celui qui est défié a pu partir entre-temps. */
    private void choisi(Player joueur, String cible, String equipement) {
        defier(joueur, Bukkit.getPlayerExact(cible), equipement);
    }

    /** @param equipement {@link #MIEN}, un modèle de config.yml, ou null pour le demander au joueur */
    private void defier(Player joueur, Player cible, String equipement) {
        if (cible == null || !cible.isOnline()) {
            joueur.sendMessage(plugin.texte("player-not-found"));
            return;
        }
        if (cible == joueur) {
            joueur.sendMessage(plugin.texte("duel-self"));
            return;
        }
        // Au défi comme à l'acceptation : ni l'un ni l'autre ne doit être refusé
        if (refuse(joueur, cible)) {
            return;
        }
        Invitation recue = invitations.get(cible.getUniqueId());
        if (recue != null && recue.invite.equals(joueur.getUniqueId())) {
            if (invitations.remove(cible.getUniqueId(), recue)) {
                accepter(joueur, cible, recue.equipement);
            }
            return;
        }
        if (invitations.containsKey(joueur.getUniqueId())) {
            joueur.sendMessage(plugin.texte("duel-already-sent"));
            return;
        }
        // Pas de choix, ou un équipement qui n'existe pas (ou plus) : la fenêtre le demande
        boolean choisi = MIEN.equals(equipement) || equipement != null && plugin.equipements().containsKey(equipement);
        if (!choisi && !plugin.equipements().isEmpty()) {
            fenetre.ouvrir(joueur, cible.getName());
            return;
        }
        inviter(joueur, cible, choisi ? equipement : MIEN);
    }

    private void inviter(Player joueur, Player cible, String equipement) {
        Invitation envoyee = new Invitation(cible.getUniqueId(), equipement);
        invitations.put(joueur.getUniqueId(), envoyee);
        joueur.sendMessage(plugin.texte("duel-sent").replace("{player}", cible.getName()));
        cible.sendMessage(defiRecu(joueur, cible, equipement));
        // Appel : seul le joueur invité l'entend
        jouer(cible, "invite-sound", "BLOCK_NOTE_BLOCK_PLING 0.6 1.5", 0.6f, 1.5f);
        // le dernier mot est {equipement} : il peut avoir des espaces
        List<String> commandes = plugin.getConfig().getStringList("duel-invitation-commands");
        if (!commandes.isEmpty()) {
            String nom = PlainTextComponentSerializer.plainText().serialize(Couleurs.composant(nomEquipement(equipement)));
            Bukkit.getScheduler().runTask(plugin, () -> commandes.forEach(commande -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                commande.replace("{cible}", cible.getName()).replace("{player}", joueur.getName()).replace("{equipement}", nom))));
        }

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            // remove(clé, valeur) : seule cette invitation expire, pas une plus récente du même joueur
            if (invitations.remove(joueur.getUniqueId(), envoyee)) {
                joueur.sendMessage(plugin.texte("duel-expired"));
            }
        }, plugin.getConfig().getLong("duel-invitation-expiry") * 20L);
    }

    /**
     * Ceux dont ce joueur a un défi encore valable, « ;Tom;tom; » : encadrés, pour qu'un menu cherche « ;Tom; » sans trouver
     * « Tomas », et aussi en minuscules. Vide sans défi.
     */
    String recusDe(UUID joueur) {
        StringBuilder noms = new StringBuilder();
        invitations.forEach((auteur, invitation) -> {
            Player p = invitation.invite.equals(joueur) ? Bukkit.getPlayer(auteur) : null;
            if (p != null) {
                noms.append(noms.isEmpty() ? ";" : "").append(p.getName()).append(';').append(p.getName().toLowerCase(Locale.ROOT)).append(';');
            }
        });
        return noms.toString();
    }

    /** Le défi reçu, cliquable en entier. Un texte de messages.yml écrit en JSON garde le clic qu'il décrit. */
    private Component defiRecu(Player auteur, Player cible, String equipement) {
        boolean mien = equipement.equals(MIEN);
        String nom = auteur.getName();
        String texte = avecScore(plugin.texte("duel-received"), score(cible, auteur))
            .replace("{player}", nom)
            .replace("{equipement}", nomEquipement(equipement))
            .replace("{garantie}", plugin.texte(mien ? "equipement.garantie-mien" : "equipement.garantie-prete"));
        if (texte.startsWith("[") || texte.startsWith("{")) {
            return JSONComponentSerializer.json().deserialize(texte);
        }
        return Couleurs.composant(texte).clickEvent(ClickEvent.runCommand("/duel " + nom));
    }

    /** Le score entre deux joueurs, écrit pour le premier ; vide tant qu'aucun des deux n'a battu l'autre. */
    private String score(Player lecteur, Player autre) {
        Scores.Score score = plugin.scores().entre(lecteur.getUniqueId(), autre.getUniqueId());
        if (score == null) {
            return "";
        }
        int ecart = score.moi() - score.autre();
        return plugin.texte(ecart > 0 ? "scores.devant" : ecart < 0 ? "scores.derriere" : "scores.egalite")
            .replace("{victoires}", plugin.texte(Math.max(score.moi(), score.autre()) > 1 ? "scores.victoires" : "scores.victoire"))
            .replace("{moi}", String.valueOf(score.moi())).replace("{autre}", String.valueOf(score.autre()))
            .replace("{player}", autre.getName());
    }

    /** Le texte avec son {score} ; sans score, la ligne qui le portait disparaît. */
    static String avecScore(String texte, String score) {
        return texte.lines().filter(ligne -> !score.isEmpty() || !ligne.contains("{score}")).collect(Collectors.joining("\n"))
            .replace("{score}", score);
    }

    private String nomEquipement(String equipement) {
        Equipement modele = plugin.equipements().get(equipement);
        return modele == null ? plugin.texte("equipement.mien") : plugin.texte("equipement.prete").replace("{nom}", modele.nom());
    }

    /** Vrai si l'un des deux ne peut pas se battre en duel maintenant ; les deux en sont alors prévenus. */
    private boolean refuse(Player auteur, Player autre) {
        for (Player concerne : List.of(auteur, autre)) {
            String cle = concerne.isDead() ? "refus-mort"
                : Refus.cle(plugin.getConfig().getMapList("refus"), p -> Refus.valeur(concerne, p), concerne::hasMetadata);
            if (cle == null) {
                continue;
            }
            String message = plugin.texte(cle).replace("{player}", concerne.getName());
            if (!message.isEmpty()) {
                auteur.sendMessage(message);
                autre.sendMessage(message);
            }
            jouer(auteur, "refus-sound", "ENTITY_VILLAGER_NO 0.6 1", 0.6f, 1.0f);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ file d'attente

    /** Un défi est accepté : le duel commence si l'arène est libre et que personne n'attend, sinon il prend son tour. */
    private void accepter(Player joueur, Player auteur, String equipement) {
        // Un nouveau défi accepté remplace celui que l'un des deux attendait déjà
        for (Player p : List.of(joueur, auteur)) {
            Rencontre ancienne = file.de(p.getUniqueId());
            if (ancienne != null) {
                retirer(ancienne);
                dire(p, "file.annule-soi", ancienne.nomAutre(p.getUniqueId()));
                dire(Bukkit.getPlayer(ancienne.autre(p.getUniqueId())), "file.autre-defi", p.getName());
            }
        }
        if (annonce == null && file.taille() == 0 && duels.isIdle()) {
            duels.startDuel(joueur, auteur, equipement);
            return;
        }
        int places = plugin.getConfig().getInt("file.taille", 5);
        if (file.taille() >= places) {
            for (Player p : List.of(joueur, auteur)) {
                p.sendMessage(plugin.texte(places > 0 ? "file.pleine" : "duel-already-in-progress"));
            }
            avancer();
            return;
        }
        Rencontre rencontre = new Rencontre(joueur.getUniqueId(), joueur.getName(), auteur.getUniqueId(), auteur.getName(), equipement);
        String place = String.valueOf(file.ajouter(rencontre));
        for (Player p : List.of(joueur, auteur)) {
            p.sendMessage(cliquable(plugin.texte("file.ajoute").replace("{player}", rencontre.nomAutre(p.getUniqueId())).replace("{place}", place)));
        }
        long minutes = plugin.getConfig().getLong("file.attente-max-minutes", 15);
        if (minutes > 0) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (rencontre != annonce && retirer(rencontre)) {
                    dire(Bukkit.getPlayer(rencontre.a()), "file.trop-long", rencontre.nomB());
                    dire(Bukkit.getPlayer(rencontre.b()), "file.trop-long", rencontre.nomA());
                }
            }, TimeUnit.MINUTES.toSeconds(minutes) * 20L);
        }
        avancer();
    }

    /** Arène libre : annonce le prochain duel de la file. Appelé à la fin de chaque duel et quand la file change. */
    void avancer() {
        while (annonce == null && duels.isIdle() && plugin.isEnabled()) {
            Rencontre prochaine = file.premiere();
            if (prochaine == null) {
                return;
            }
            if (!possible(prochaine)) {
                file.retirer(prochaine);
                direPlaces(1);
                continue;
            }
            annonce = prochaine;
            int secondes = Math.max(0, plugin.getConfig().getInt("file.annonce-secondes", 5));
            for (Player p : List.of(Bukkit.getPlayer(prochaine.a()), Bukkit.getPlayer(prochaine.b()))) {
                String adversaire = prochaine.nomAutre(p.getUniqueId());
                p.sendMessage(cliquable(plugin.texte("file.bientot").replace("{player}", adversaire).replace("{secondes}", String.valueOf(secondes))));
                DuelManager.titre(p, plugin.texte("file.bientot-titre").replace("{player}", adversaire), 5, secondes * 20, 5);
                jouer(p, "invite-sound", "BLOCK_NOTE_BLOCK_PLING 0.6 1.5", 0.6f, 1.5f);
            }
            departAnnonce = Bukkit.getScheduler().runTaskLater(plugin, () -> partir(prochaine), secondes * 20L);
        }
    }

    private void partir(Rencontre rencontre) {
        annonce = null;
        departAnnonce = null;
        file.retirer(rencontre);
        if (possible(rencontre)) {
            duels.startDuel(Bukkit.getPlayer(rencontre.a()), Bukkit.getPlayer(rencontre.b()), rencontre.equipement());
        }
        direPlaces(1);
        avancer();
    }

    /** Vrai si les deux joueurs peuvent se battre maintenant ; sinon ils savent pourquoi, et que leur duel est annulé. */
    private boolean possible(Rencontre rencontre) {
        Player a = Bukkit.getPlayer(rencontre.a());
        Player b = Bukkit.getPlayer(rencontre.b());
        if (a != null && b != null && !refuse(a, b)) {
            return true;
        }
        dire(a, "file.annule", rencontre.nomB());
        dire(b, "file.annule", rencontre.nomA());
        return false;
    }

    /** Vrai si le joueur attendait un duel : il en sort, l'autre le sait. */
    private boolean quitterFile(Player joueur) {
        Rencontre rencontre = file.de(joueur.getUniqueId());
        if (rencontre == null) {
            return false;
        }
        retirer(rencontre);
        dire(joueur, "file.quittee", rencontre.nomAutre(joueur.getUniqueId()));
        dire(Bukkit.getPlayer(rencontre.autre(joueur.getUniqueId())), "file.quittee-par", joueur.getName());
        avancer();
        return true;
    }

    /** Retire une rencontre de la file (son départ annoncé compris) ; les suivantes apprennent leur nouvelle place. */
    private boolean retirer(Rencontre rencontre) {
        int place = file.retirer(rencontre);
        if (place == 0) {
            return false;
        }
        if (rencontre == annonce) {
            annonce = null;
            departAnnonce.cancel();
            departAnnonce = null;
        }
        direPlaces(place);
        return true;
    }

    /** Dit leur place à ceux qui viennent d'avancer : toute la file à partir de cette place. */
    private void direPlaces(int depuis) {
        List<Rencontre> liste = file.liste();
        for (int i = depuis - 1; i < liste.size(); i++) {
            Rencontre r = liste.get(i);
            String place = String.valueOf(i + 1);
            for (UUID id : List.of(r.a(), r.b())) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    p.sendMessage(plugin.texte("file.place").replace("{player}", r.nomAutre(id)).replace("{place}", place));
                }
            }
        }
    }

    /** Les duels en attente, pour /shduels status. */
    List<Rencontre> enAttente() {
        return file.liste();
    }

    // ------------------------------------------------------------------ revanche

    /** Fin d'un duel, les deux joueurs de retour : chacun peut proposer une revanche d'un clic. */
    void proposerRevanche(Player a, Player b, String equipement) {
        long secondes = plugin.getConfig().getLong("revanche-secondes", 120);
        if (secondes <= 0) {
            return;
        }
        long fin = System.nanoTime() + TimeUnit.SECONDS.toNanos(secondes);
        proposer(a, b, equipement, fin);
        proposer(b, a, equipement, fin);
    }

    private void proposer(Player joueur, Player adversaire, String equipement, long fin) {
        revanches.put(joueur.getUniqueId(), new Revanche(adversaire.getUniqueId(), equipement, fin));
        String texte = avecScore(plugin.texte("revanche.proposer"), score(joueur, adversaire));
        joueur.sendMessage(Couleurs.composant(texte.replace("{player}", adversaire.getName()))
            .hoverEvent(Couleurs.composant(plugin.texte("revanche.aide").replace("{player}", adversaire.getName())
                .replace("{equipement}", nomEquipement(equipement))))
            .clickEvent(ClickEvent.runCommand("/duel " + REVANCHE)));
    }

    private void revanche(Player joueur) {
        Revanche possible = revanches.get(joueur.getUniqueId());
        if (possible == null || possible.fin() - System.nanoTime() < 0) {
            revanches.remove(joueur.getUniqueId());
            joueur.sendMessage(plugin.texte("revanche.finie"));
            return;
        }
        // Un défi comme un autre : une seule demande à la fois, et si l'autre a déjà cliqué, c'est oui
        defier(joueur, Bukkit.getPlayer(possible.adversaire()), possible.equipement());
    }

    // ------------------------------------------------------------------ départ d'un joueur

    @EventHandler
    public void depart(PlayerQuitEvent evenement) {
        UUID id = evenement.getPlayer().getUniqueId();
        invitations.remove(id);
        revanches.remove(id);
        Rencontre rencontre = file.de(id);
        if (rencontre != null) {
            retirer(rencontre);
            dire(Bukkit.getPlayer(rencontre.autre(id)), "file.parti", evenement.getPlayer().getName());
            // Au tick suivant : pendant cet évènement, celui qui part compte encore comme présent
            Bukkit.getScheduler().runTask(plugin, this::avancer);
        }
    }

    // ------------------------------------------------------------------ outils

    private void dire(Player joueur, String cle, String autre) {
        if (joueur != null) {
            joueur.sendMessage(plugin.texte(cle).replace("{player}", autre));
        }
    }

    /** Un message dont le clic lance /duel : quitter la file. */
    private static Component cliquable(String texte) {
        return Couleurs.composant(texte).clickEvent(ClickEvent.runCommand("/duel"));
    }

    private void jouer(Player joueur, String cle, String defaut, float volume, float hauteur) {
        Son son = duels.son(cle, defaut, volume, hauteur);
        if (son != null) {
            son.jouer(joueur);
        }
    }
}
