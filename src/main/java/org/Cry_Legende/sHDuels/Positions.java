package org.Cry_Legende.sHDuels;

import org.bukkit.Location;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.potion.PotionEffect;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Où remettre un duelliste, et les potions qu'il avait en entrant : temp_data.yml, relu quand il revient après une déconnexion ou un arrêt
 * brutal. Écrit hors du fil du jeu : un inventaire mis de côté a son propre fichier, écrit avant d'être vidé (voir {@link Vestiaire}).
 */
final class Positions {

    private final File fichier;
    private final Logger log;
    /** Lance une écriture hors du fil du jeu ; sans effet à l'arrêt du plugin, qui appelle {@link #ecrire}. */
    private final Executor plusTard;
    private final Object ecriture = new Object();
    private YamlConfiguration yaml;
    private boolean modifie;

    Positions(File fichier, Logger log, Executor plusTard) {
        this.fichier = fichier;
        this.log = log;
        this.plusTard = plusTard;
    }

    /** Ce que ce joueur avait en entrant dans son duel, ou null. */
    synchronized DuelManager.PlayerData de(UUID joueur) {
        Location lieu = yaml().getLocation(joueur + ".originalLocation");
        if (lieu == null) {
            return null;
        }
        List<PotionEffect> effets = new ArrayList<>();
        for (Object o : yaml().getList(joueur + ".effets", List.of())) {
            if (o instanceof PotionEffect effet) {
                effets.add(effet);
            }
        }
        return new DuelManager.PlayerData(lieu, effets, yaml().getDouble(joueur + ".absorption"));
    }

    synchronized void noter(UUID joueur, DuelManager.PlayerData avant) {
        yaml().set(joueur + ".originalLocation", avant.lieu());
        yaml().set(joueur + ".effets", avant.effets().isEmpty() ? null : List.copyOf(avant.effets()));
        yaml().set(joueur + ".absorption", avant.absorption() > 0 ? avant.absorption() : null);
        change();
    }

    synchronized void oublier(UUID joueur) {
        if (yaml().contains(joueur.toString())) {
            yaml().set(joueur.toString(), null);
            change();
        }
    }

    private void change() {
        modifie = true;
        plusTard.execute(this::ecrire);
    }

    /** Lu à la première demande : un monde chargé après le plugin est alors là, une position n'est pas lue vide puis effacée. */
    private YamlConfiguration yaml() {
        if (yaml == null) {
            yaml = new YamlConfiguration();
            if (fichier.exists()) {
                try {
                    yaml.load(fichier);
                } catch (IOException | InvalidConfigurationException e) {
                    File garde = new File(fichier.getParentFile(), fichier.getName() + ".illisible");
                    log.log(Level.SEVERE, fichier.getName() + " illisible, gardé sous le nom " + garde.getName()
                        + " : un joueur parti pendant un duel ne sera pas replacé", e);
                    fichier.renameTo(garde);
                    yaml = new YamlConfiguration();
                }
            }
        }
        return yaml;
    }

    /** Écrit le fichier en entier (fichier temporaire puis remplacement) s'il a changé. */
    void ecrire() {
        synchronized (ecriture) {
            String texte;
            synchronized (this) {
                if (!modifie) {
                    return;
                }
                modifie = false;
                texte = yaml.saveToString();
            }
            try {
                Path temporaire = new File(fichier.getParentFile(), fichier.getName() + ".tmp").toPath();
                Files.writeString(temporaire, texte, StandardCharsets.UTF_8);
                Files.move(temporaire, fichier.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                log.log(Level.SEVERE, "Impossible d'écrire " + fichier.getName(), e);
            }
        }
    }
}
