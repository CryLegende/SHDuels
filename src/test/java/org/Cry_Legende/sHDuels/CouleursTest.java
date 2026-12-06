package org.Cry_Legende.sHDuels;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.ChatColor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CouleursTest {

    private static final String[] TEXTES = {
        "&8&l« &c&lSH &8&l» &7Un duel est déjà en cours!",
        "&aMajuscule &A et minuscule, &r reset, &k&l&m&n&o styles",
        "pas de code, 100 % et & seul, fin &",
        "&&a doublé, &z inconnu, &x hex",
        "",
    };

    @Test
    void sectionsSuitLaRegleDeTranslateAlternateColorCodes() {
        for (String texte : TEXTES) {
            assertEquals(ChatColor.translateAlternateColorCodes('&', texte), Couleurs.sections(texte), texte);
        }
    }

    @Test
    void sectionsNeFaitPasPlanterUnTexteAbsent() {
        assertEquals("", Couleurs.sections(null));
    }

    @Test
    void composantGardeLeTexteSansLesCodes() {
        String rendu = PlainTextComponentSerializer.plainText().serialize(Couleurs.composant(Couleurs.sections("&8&l» &a3 &8&l«")));
        assertEquals("» 3 «", rendu);
    }
}
