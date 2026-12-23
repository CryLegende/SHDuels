package org.Cry_Legende.sHDuels;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Liste « refus » de config.yml : un duel est refusé quand un placeholder d'un des deux joueurs vaut l'une des valeurs, ou quand
 * un autre plugin a posé une métadonnée sur l'un d'eux (parcours en cours).
 */
final class Refus {

    private Refus() {
    }

    /** Clé de messages.yml de la première règle qui refuse ce joueur, ou null. */
    static String cle(List<Map<?, ?>> regles, UnaryOperator<String> valeur, Predicate<String> metadonnee) {
        for (Map<?, ?> regle : regles) {
            if (regle.get("metadonnee") instanceof String nom) {
                if (metadonnee.test(nom)) {
                    return String.valueOf(regle.get("message"));
                }
                continue;
            }
            if (!(regle.get("placeholder") instanceof String placeholder) || !(regle.get("valeurs") instanceof List<?> refusees)) {
                continue;
            }
            String lue = valeur.apply(placeholder).trim();
            // Placeholder non résolu (rendu tel quel) : pas de refus
            if (!lue.equals(placeholder) && refusees.stream().anyMatch(v -> String.valueOf(v).equalsIgnoreCase(lue))) {
                return String.valueOf(regle.get("message"));
            }
        }
        return null;
    }

    /** Valeur du placeholder pour ce joueur ; rendu tel quel sans PlaceholderAPI. */
    static String valeur(Player joueur, String placeholder) {
        return Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")
            ? PlaceholderAPI.setPlaceholders(joueur, placeholder) : placeholder;
    }
}
