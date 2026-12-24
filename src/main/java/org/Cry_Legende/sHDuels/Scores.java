package org.Cry_Legende.sHDuels;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Les victoires de chaque paire de joueurs, gardées dans scores.yml. Une paire sans duel gagné depuis un certain nombre de jours est
 * oubliée : le fichier ne grossit pas sans fin.
 */
final class Scores {

    /** Victoires des deux joueurs, vues par l'un d'eux. */
    record Score(int moi, int autre) {
    }

    /** Victoires des deux joueurs, dans l'ordre de la clé, et jour du dernier duel gagné. */
    private record Paire(int premier, int second, LocalDate dernier) {
    }

    private static final String SEPARATEUR = "_";

    private final File fichier;
    private final Logger log;
    private final Map<String, Paire> paires = new ConcurrentHashMap<>();
    private volatile boolean modifie;

    Scores(File fichier, Logger log) {
        this.fichier = fichier;
        this.log = log;
    }

    private static boolean dansLOrdre(UUID a, UUID b) {
        return a.compareTo(b) < 0;
    }

    /** Une seule entrée par paire, quel que soit celui qui demande. */
    private static String cle(UUID a, UUID b) {
        return dansLOrdre(a, b) ? a + SEPARATEUR + b : b + SEPARATEUR + a;
    }

    /** Compte une victoire. À faire suivre de {@link #ecrire}, hors du fil principal. */
    void victoire(UUID gagnant, UUID perdant, LocalDate jour) {
        boolean premier = dansLOrdre(gagnant, perdant);
        Paire une = new Paire(premier ? 1 : 0, premier ? 0 : 1, jour);
        paires.merge(cle(gagnant, perdant), une,
            (avant, ajout) -> new Paire(avant.premier() + ajout.premier(), avant.second() + ajout.second(), jour));
        modifie = true;
    }

    /** Le score entre deux joueurs, du point de vue du premier ; null si aucun des deux n'a encore battu l'autre. */
    Score entre(UUID moi, UUID autre) {
        Paire paire = paires.get(cle(moi, autre));
        if (paire == null) {
            return null;
        }
        return dansLOrdre(moi, autre) ? new Score(paire.premier(), paire.second()) : new Score(paire.second(), paire.premier());
    }

    /** Au démarrage. Un fichier illisible est gardé de côté : le prochain duel n'écrit pas par-dessus. */
    void lire() {
        if (!fichier.exists()) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(fichier);
        } catch (IOException | InvalidConfigurationException e) {
            File garde = new File(fichier.getParentFile(), fichier.getName() + ".illisible");
            log.log(Level.SEVERE, fichier.getName() + " illisible, gardé sous le nom " + garde.getName() + " : les scores repartent de zéro", e);
            fichier.renameTo(garde);
            return;
        }
        for (String nom : yaml.getKeys(false)) {
            ConfigurationSection section = yaml.getConfigurationSection(nom);
            String[] joueurs = nom.split(SEPARATEUR);
            try {
                UUID a = UUID.fromString(joueurs[0]);
                UUID b = UUID.fromString(joueurs[1]);
                int deA = section.getInt("premier");
                int deB = section.getInt("second");
                // Un compte transféré change d'identifiant dans le fichier : l'ordre de la paire est refait
                boolean ordre = dansLOrdre(a, b);
                paires.put(cle(a, b), new Paire(ordre ? deA : deB, ordre ? deB : deA, LocalDate.parse(section.getString("dernier", ""))));
            } catch (RuntimeException e) {
                log.warning(fichier.getName() + " : entrée « " + nom + " » illisible, ignorée.");
            }
        }
    }

    /**
     * Écrit le fichier en entier (fichier temporaire puis remplacement) s'il a changé, sans les paires oubliées.
     *
     * @param plusVieux dernier jour de duel encore gardé, null pour tout garder
     */
    synchronized void ecrire(LocalDate plusVieux) {
        if (!modifie) {
            return;
        }
        modifie = false;
        if (plusVieux != null) {
            paires.values().removeIf(paire -> paire.dernier().isBefore(plusVieux));
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("Victoires de chaque paire de joueurs, écrites par le plugin : ne pas modifier serveur allumé."));
        paires.forEach((cle, paire) -> {
            yaml.set(cle + ".premier", paire.premier());
            yaml.set(cle + ".second", paire.second());
            yaml.set(cle + ".dernier", paire.dernier().toString());
        });
        try {
            Path temporaire = new File(fichier.getParentFile(), fichier.getName() + ".tmp").toPath();
            Files.writeString(temporaire, yaml.saveToString(), StandardCharsets.UTF_8);
            Files.move(temporaire, fichier.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            modifie = true;
            log.log(Level.SEVERE, "Impossible d'écrire " + fichier.getName(), e);
        }
    }
}
