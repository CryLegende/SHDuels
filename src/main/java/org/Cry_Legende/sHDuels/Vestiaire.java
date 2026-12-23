package org.Cry_Legende.sHDuels;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Les inventaires mis de côté pendant un duel à équipement prêté : un fichier par joueur, {@code prets/<uuid>.yml}.
 * <p>
 * <b>Rien ne se perd.</b> Le fichier est écrit en entier avant de vider l'inventaire, et effacé longtemps après l'avoir rendu.
 * Le retour se fait à la fin du duel, au départ du joueur, à l'arrêt du plugin ou, après un arrêt brutal, à sa connexion suivante.
 * <p>
 * <b>Rien ne se double.</b> Deux marques enregistrées dans le fichier du joueur, avec son inventaire, disent à quel moment ce
 * fichier a été écrit : {@code en_duel} (l'inventaire est l'équipement du duel de ce jeton) et {@code rendu} (l'inventaire de ce
 * jeton est rendu, puis ses objets reçus aussi). Le serveur écrit les fichiers des joueurs en différé : c'est cette marque, et non la
 * présence du fichier de prêt, qui décide à la connexion.
 * <p>
 * Un objet qui arrive pendant le duel (vote, quête, clé, échange) ne porte pas la marque de l'équipement : il est retiré aussitôt,
 * ajouté au fichier, et donné après l'inventaire. Tout se passe sur le fil principal, sauf l'effacement des fichiers.
 */
final class Vestiaire {

    /** Fin de la marque « rendu » quand les objets reçus ont été donnés eux aussi. */
    private static final String FINI = "/fini";
    /** Délai avant d'effacer un fichier rendu : le serveur a largement écrit le fichier du joueur. */
    private static final long EFFACER_APRES_SECONDES = 30;
    /** Ticks après une connexion avant de donner les objets reçus : le joueur est replacé, ses pages sont chargées. */
    private static final long DONNER_APRES_TICKS = 40;

    /** Ce qu'un joueur avait en entrant dans le duel, et ce qui lui est arrivé depuis. */
    private static final class Depot {
        final String jeton;
        final ItemStack[] contenu;
        final int enMain;
        /** Tenus à la souris ou posés dans une grille quand l'inventaire était plein. */
        final List<ItemStack> poses;
        final List<ItemStack> recus;

        Depot(String jeton, ItemStack[] contenu, int enMain, List<ItemStack> poses, List<ItemStack> recus) {
            this.jeton = jeton;
            this.contenu = contenu;
            this.enMain = enMain;
            this.poses = poses;
            this.recus = recus;
        }
    }

    private final SHDuels plugin;
    private final Pages pages;
    private final File dossier;
    private final NamespacedKey objet;
    private final NamespacedKey enDuel;
    private final NamespacedKey rendu;
    /** Joueurs qui portent un équipement prêté. */
    private final Map<UUID, Depot> depots = new ConcurrentHashMap<>();
    /** Inventaire rendu, objets reçus pas encore donnés. */
    private final Map<UUID, Depot> aDonner = new ConcurrentHashMap<>();
    /** Fichiers présents : joueur et jeton (vide pour un fichier d'avant ce démarrage, pas encore lu). */
    private final Map<UUID, String> fichiers = new ConcurrentHashMap<>();
    /** Inventaires en train d'être fermés : ce que le jeu jette faute de place. */
    private final Map<UUID, List<ItemStack>> fermetures = new ConcurrentHashMap<>();
    private volatile Set<NamespacedKey> interfaces = Set.of();

    Vestiaire(SHDuels plugin, Pages pages) {
        this.plugin = plugin;
        this.pages = pages;
        this.dossier = new File(plugin.getDataFolder(), "prets");
        this.objet = new NamespacedKey(plugin, "pret");
        this.enDuel = new NamespacedKey(plugin, "en_duel");
        this.rendu = new NamespacedKey(plugin, "rendu");
        String[] noms = dossier.list((d, nom) -> nom.endsWith(".yml"));
        for (String nom : noms == null ? new String[0] : noms) {
            try {
                fichiers.put(UUID.fromString(nom.substring(0, nom.length() - 4)), "");
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("prets/" + nom + " : nom de fichier inattendu, laissé en place.");
            }
        }
    }

    /** Clé des objets prêtés. */
    NamespacedKey marque() {
        return objet;
    }

    /** Objets d'interface d'autres plugins (clés de données) : ni prêtés, ni reçus, laissés en place. */
    void interfaces(Collection<String> cles) {
        Set<NamespacedKey> lues = new HashSet<>();
        for (String cle : cles) {
            NamespacedKey k = NamespacedKey.fromString(cle.trim().toLowerCase(Locale.ROOT));
            if (k == null) {
                plugin.getLogger().warning("config.yml, objets-interface : clé invalide « " + cle + " », ignorée.");
            } else {
                lues.add(k);
            }
        }
        interfaces = Set.copyOf(lues);
    }

    /** Vrai tant que ce joueur porte un équipement prêté. */
    boolean porte(Player joueur) {
        return depots.containsKey(joueur.getUniqueId());
    }

    boolean estPrete(ItemStack o) {
        return !Equipement.vide(o) && o.getPersistentDataContainer().has(objet);
    }

    private boolean estInterface(ItemStack o) {
        if (!Equipement.vide(o)) {
            for (NamespacedKey cle : interfaces) {
                if (o.getPersistentDataContainer().has(cle)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Ni objet prêté, ni objet d'interface : il est arrivé pendant le duel. */
    private boolean estRecu(ItemStack o) {
        return !Equipement.vide(o) && !o.getPersistentDataContainer().has(objet) && !estInterface(o);
    }

    /** Vrai si l'inventaire porté est celui du joueur, dans un mode de jeu où le serveur en est maître. */
    boolean libre(Player joueur) {
        return switch (joueur.getGameMode()) {
            case SURVIVAL, ADVENTURE -> !joueur.isDead() && !porte(joueur) && !aDonner.containsKey(joueur.getUniqueId()) && pages.libres(joueur);
            default -> false;
        };
    }

    // ------------------------------------------------------------------ prêt

    /**
     * Met de côté l'inventaire de chaque joueur, puis lui donne l'équipement. Tous les fichiers sont écrits avant de vider le
     * premier inventaire.
     *
     * @return faux si un fichier n'a pas pu être écrit : chacun a alors gardé son inventaire
     */
    boolean preter(Equipement equipement, List<Player> joueurs) {
        List<Depot> prets = new ArrayList<>();
        for (Player joueur : joueurs) {
            List<ItemStack> poses = fermer(joueur);
            PlayerInventory inventaire = joueur.getInventory();
            Depot depot = new Depot(UUID.randomUUID().toString(), copie(inventaire.getContents()), inventaire.getHeldItemSlot(),
                poses, new ArrayList<>());
            prets.add(depot);
            if (!ecrire(joueur, depot)) {
                for (int i = 0; i < prets.size(); i++) {
                    Player rester = joueurs.get(i);
                    effacer(rester.getUniqueId(), prets.get(i).jeton);
                    pages.donner(rester, prets.get(i).poses);
                }
                return false;
            }
        }
        for (int i = 0; i < prets.size(); i++) {
            Player joueur = joueurs.get(i);
            Depot depot = prets.get(i);
            depots.put(joueur.getUniqueId(), depot);
            joueur.getInventory().clear();
            joueur.getPersistentDataContainer().set(enDuel, PersistentDataType.STRING, depot.jeton);
            pages.bloquer(joueur);
            equipement.poser(joueur.getInventory());
        }
        return true;
    }

    /**
     * Met l'inventaire au repos avant de le copier ou de le remplacer. Ce qui est tenu à la souris ou posé dans une grille retourne
     * dans l'inventaire ; ce qui n'y tient pas, et que le jeu jetterait, est rendu ici (voir {@link #garder}).
     */
    private List<ItemStack> fermer(Player joueur) {
        PlayerInventory inventaire = joueur.getInventory();
        if (estInterface(inventaire.getItemInOffHand())) {
            // Bouclier temporaire du blocage à l'épée (SHCombat) : l'objet qu'il remplace revient dès que le joueur change d'objet
            // en main. Rendu maintenant, sinon il le serait plus tard, par-dessus ce qui est posé ici
            new PlayerItemHeldEvent(joueur, inventaire.getHeldItemSlot(), inventaire.getHeldItemSlot()).callEvent();
        }
        List<ItemStack> sansPlace = new ArrayList<>();
        fermetures.put(joueur.getUniqueId(), sansPlace);
        try {
            joueur.closeInventory();
        } finally {
            fermetures.remove(joueur.getUniqueId());
        }
        return sansPlace;
    }

    /** Objet jeté : vrai s'il l'est par la fermeture de {@link #fermer}, qui le garde. L'appelant annule alors le jet. */
    boolean garder(Player joueur, Item jete) {
        List<ItemStack> sansPlace = fermetures.get(joueur.getUniqueId());
        if (sansPlace == null) {
            return false;
        }
        sansPlace.add(jete.getItemStack().clone());
        // Un jet annulé retourne dans l'inventaire : vidé, il n'y revient pas une seconde fois
        jete.setItemStack(ItemStack.empty());
        return true;
    }

    // ------------------------------------------------------------------ objets reçus pendant le duel

    /** Retire des équipements prêtés ce qui est arrivé d'ailleurs et le garde pour la fin. Toutes les 10 ticks. */
    void ranger() {
        for (Map.Entry<UUID, Depot> entree : depots.entrySet()) {
            Player joueur = Bukkit.getPlayer(entree.getKey());
            if (joueur == null || joueur.isDead()) {
                continue;
            }
            List<ItemStack> recus = prendreRecus(joueur);
            if (recus.isEmpty()) {
                continue;
            }
            Depot depot = entree.getValue();
            int avant = depot.recus.size();
            depot.recus.addAll(recus);
            if (!ecrire(joueur, depot)) {
                // Rien ne quitte l'inventaire sans être écrit : l'objet y reste, il est rendu à la fin quand même
                depot.recus.subList(avant, depot.recus.size()).clear();
                recus.forEach(o -> joueur.getInventory().addItem(o));
                continue;
            }
            joueur.saveData();
            joueur.sendMessage(plugin.texte("pret.recu"));
        }
    }

    private List<ItemStack> prendreRecus(Player joueur) {
        List<ItemStack> recus = new ArrayList<>();
        PlayerInventory inventaire = joueur.getInventory();
        ItemStack[] contenu = inventaire.getContents();
        for (int i = 0; i < contenu.length; i++) {
            if (estRecu(contenu[i])) {
                recus.add(contenu[i].clone());
                inventaire.setItem(i, null);
            }
        }
        if (estRecu(joueur.getItemOnCursor())) {
            recus.add(joueur.getItemOnCursor().clone());
            joueur.setItemOnCursor(null);
        }
        return recus;
    }

    // ------------------------------------------------------------------ retour

    /**
     * Fin d'un duel, ou départ, avec son propre équipement : ce que le joueur tient à la souris, et un trident lancé resté dans
     * l'arène, lui reviennent.
     */
    void reprendre(Player joueur, World arene) {
        List<ItemStack> objets = fermer(joueur);
        if (arene != null) {
            for (Trident trident : arene.getEntitiesByClass(Trident.class)) {
                if (joueur.getUniqueId().equals(trident.getOwnerUniqueId()) && trident.getPickupStatus() == Trident.PickupStatus.ALLOWED) {
                    objets.add(trident.getItemStack());
                    trident.remove();
                }
            }
        }
        pages.donner(joueur, objets);
    }

    /** Remplace l'équipement prêté par l'inventaire du joueur. Sans effet s'il n'en porte pas. À faire suivre de {@link #donner}. */
    void remettre(Player joueur) {
        Depot depot = depots.remove(joueur.getUniqueId());
        if (depot == null) {
            return;
        }
        List<ItemStack> sansPlace = fermer(joueur);
        if (depot.jeton.equals(lireMarque(joueur, enDuel))) {
            List<ItemStack> recus = prendreRecus(joueur);
            sansPlace.stream().filter(this::estRecu).forEach(recus::add);
            if (!recus.isEmpty()) {
                depot.recus.addAll(recus);
                ecrire(joueur, depot);
            }
        }
        PlayerInventory inventaire = joueur.getInventory();
        inventaire.clear();
        inventaire.setContents(copie(depot.contenu));
        inventaire.setHeldItemSlot(depot.enMain);
        joueur.getPersistentDataContainer().remove(enDuel);
        joueur.getPersistentDataContainer().set(rendu, PersistentDataType.STRING, depot.jeton);
        pages.debloquer(joueur);
        aDonner.put(joueur.getUniqueId(), depot);
    }

    /** Donne ce qui est arrivé pendant le duel, une fois le joueur replacé, puis enregistre le joueur. */
    void donner(Player joueur) {
        Depot depot = aDonner.remove(joueur.getUniqueId());
        if (depot == null) {
            return;
        }
        pages.donner(joueur, depot.poses);
        pages.donner(joueur, depot.recus);
        joueur.getPersistentDataContainer().set(rendu, PersistentDataType.STRING, depot.jeton + FINI);
        joueur.saveData();
        joueur.sendMessage(plugin.texte(depot.recus.isEmpty() ? "pret.rendu" : "pret.rendu-et-recus"));
        plugin.getLogger().info("[Duel] Inventaire rendu à " + joueur.getName()
            + (depot.recus.isEmpty() ? "." : ", avec " + depot.recus.size() + " objet(s) reçu(s) pendant le duel."));
        effacerPlusTard(joueur.getUniqueId(), depot.jeton);
    }

    /**
     * Connexion (ou plugin rechargé) : rend un inventaire encore ici après un arrêt brutal, ou seulement les objets reçus si
     * l'inventaire était déjà rendu, ou rien si tout l'était.
     *
     * @return vrai si l'inventaire vient d'être rendu : le joueur revient d'un duel interrompu
     */
    boolean verifier(Player joueur) {
        UUID id = joueur.getUniqueId();
        String connu = fichiers.get(id);
        if (connu == null) {
            return false;
        }
        String marque = lireMarque(joueur, rendu);
        if ((connu + FINI).equals(marque)) {
            effacer(id, connu);
            return false;
        }
        Depot depot = lire(id);
        if (depot == null) {
            return false;
        }
        if ((depot.jeton + FINI).equals(marque)) {
            effacer(id, connu);
            return false;
        }
        fichiers.put(id, depot.jeton);
        boolean dejaRendu = depot.jeton.equals(marque);
        if (dejaRendu) {
            aDonner.put(id, depot);
        } else {
            plugin.getLogger().info("[Duel] Inventaire de " + joueur.getName() + " gardé depuis un duel interrompu : rendu.");
            if (joueur.isDead()) {
                joueur.spigot().respawn();
            }
            depots.put(id, depot);
            remettre(joueur);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (joueur.isConnected()) {
                donner(joueur);
            }
        }, DONNER_APRES_TICKS);
        return !dejaRendu;
    }

    /** Départ du joueur : inventaire rendu tout de suite, avant que le serveur n'enregistre le joueur. */
    void depart(Player joueur) {
        if (porte(joueur)) {
            try {
                remettre(joueur);
                donner(joueur);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "[Duel] Inventaire de " + joueur.getName() + " non rendu au départ, gardé dans prets/", e);
            }
        }
        // Reparti juste après une connexion : le fichier est encore là, la suivante donnera ce qui reste
        aDonner.remove(joueur.getUniqueId());
    }

    // ------------------------------------------------------------------ fichiers

    private File fichier(UUID id) {
        return new File(dossier, id + ".yml");
    }

    /** Écrit le fichier en entier (fichier temporaire puis remplacement), après l'avoir relu en mémoire. */
    private boolean ecrire(Player joueur, Depot depot) {
        UUID id = joueur.getUniqueId();
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("joueur", joueur.getName());
            yaml.set("jeton", depot.jeton);
            yaml.set("case", depot.enMain);
            yaml.set("contenu", encoder(depot.contenu));
            yaml.set("poses", encoder(depot.poses.toArray(ItemStack[]::new)));
            yaml.set("recus", encoder(depot.recus.toArray(ItemStack[]::new)));
            synchronized (fichiers) {
                Files.createDirectories(dossier.toPath());
                Path temporaire = new File(dossier, id + ".tmp").toPath();
                Files.writeString(temporaire, yaml.saveToString(), StandardCharsets.UTF_8);
                Files.move(temporaire, fichier(id).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                fichiers.put(id, depot.jeton);
            }
            return true;
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Inventaire de " + joueur.getName() + " impossible à mettre de côté", e);
            return false;
        }
    }

    /** Null si le fichier est illisible : il reste en place et la console le dit. */
    private Depot lire(UUID id) {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(fichier(id));
            String jeton = yaml.getString("jeton");
            ItemStack[] contenu = decoder(yaml.getString("contenu"));
            if (jeton == null || contenu.length == 0) {
                throw new InvalidConfigurationException("fichier incomplet");
            }
            return new Depot(jeton, contenu, Math.clamp(yaml.getInt("case"), 0, 8), liste(decoder(yaml.getString("poses"))),
                liste(decoder(yaml.getString("recus"))));
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "prets/" + id + ".yml illisible : inventaire à rendre à la main (/sauvegardes), "
                + "fichier gardé.", e);
            return null;
        }
    }

    private void effacerPlusTard(UUID id, String jeton) {
        // Plugin en cours d'arrêt : le fichier reste, la marque du joueur dit à sa prochaine connexion qu'il est rendu
        if (plugin.isEnabled()) {
            Bukkit.getAsyncScheduler().runDelayed(plugin, t -> effacer(id, jeton), EFFACER_APRES_SECONDES, TimeUnit.SECONDS);
        }
    }

    /** Efface le fichier de ce jeton-là : un nouveau duel du même joueur a pu écrire le sien entre-temps. */
    private void effacer(UUID id, String jeton) {
        synchronized (fichiers) {
            if (jeton != null && fichiers.remove(id, jeton)) {
                try {
                    Files.deleteIfExists(fichier(id).toPath());
                } catch (IOException e) {
                    plugin.getLogger().log(Level.WARNING, "prets/" + id + ".yml déjà rendu mais impossible à effacer", e);
                }
            }
        }
    }

    /** Objets en octets (NBT avec sa version), relus aussitôt : une pile que le jeu refuse ne part pas dans un fichier inutilisable. */
    private static String encoder(ItemStack[] objets) {
        byte[] octets = ItemStack.serializeItemsAsBytes(objets);
        ItemStack[] relus = ItemStack.deserializeItemsFromBytes(octets);
        for (int i = 0; i < objets.length; i++) {
            if (Equipement.vide(objets[i]) ? !Equipement.vide(relus[i])
                : Equipement.vide(relus[i]) || relus[i].getType() != objets[i].getType() || relus[i].getAmount() != objets[i].getAmount()) {
                throw new IllegalStateException("objet mal relu : " + objets[i]);
            }
        }
        return Base64.getEncoder().encodeToString(octets);
    }

    private static ItemStack[] decoder(String texte) {
        return texte == null ? new ItemStack[0] : ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(texte));
    }

    private static List<ItemStack> liste(ItemStack[] objets) {
        return new ArrayList<>(Arrays.stream(objets).filter(o -> !Equipement.vide(o)).toList());
    }

    private static ItemStack[] copie(ItemStack[] objets) {
        return Arrays.stream(objets).map(o -> Equipement.vide(o) ? null : o.clone()).toArray(ItemStack[]::new);
    }

    private static String lireMarque(Player joueur, NamespacedKey cle) {
        return joueur.getPersistentDataContainer().get(cle, PersistentDataType.STRING);
    }
}
