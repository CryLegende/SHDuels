package org.Cry_Legende.sHDuels;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Les duels acceptés qui attendent l'arène, dans l'ordre d'arrivée. Un joueur n'est que dans un seul. */
final class FileDuels {

    /** Deux joueurs d'accord pour se battre, avec leurs noms du moment et l'équipement choisi (voir {@link Defis}). */
    record Rencontre(UUID a, String nomA, UUID b, String nomB, String equipement) {

        boolean contient(UUID joueur) {
            return a.equals(joueur) || b.equals(joueur);
        }

        UUID autre(UUID joueur) {
            return a.equals(joueur) ? b : a;
        }

        String nomAutre(UUID joueur) {
            return a.equals(joueur) ? nomB : nomA;
        }
    }

    private final List<Rencontre> attente = new ArrayList<>();

    /** Ajoute la rencontre en dernier et rend sa place (1 = la prochaine). */
    synchronized int ajouter(Rencontre rencontre) {
        attente.add(rencontre);
        return attente.size();
    }

    /** La rencontre où ce joueur attend, ou null. */
    synchronized Rencontre de(UUID joueur) {
        for (Rencontre r : attente) {
            if (r.contient(joueur)) {
                return r;
            }
        }
        return null;
    }

    /** Retire cette rencontre-là (pas une autre des mêmes joueurs) et rend la place qu'elle avait, 0 si elle n'y était plus. */
    synchronized int retirer(Rencontre rencontre) {
        for (int i = 0; i < attente.size(); i++) {
            if (attente.get(i) == rencontre) {
                attente.remove(i);
                return i + 1;
            }
        }
        return 0;
    }

    synchronized Rencontre premiere() {
        return attente.isEmpty() ? null : attente.getFirst();
    }

    synchronized int taille() {
        return attente.size();
    }

    /** Copie de la file, la prochaine rencontre d'abord. */
    synchronized List<Rencontre> liste() {
        return List.copyOf(attente);
    }
}
