package org.Cry_Legende.sHDuels;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Les textes composés d'un duel : la vie du gagnant en cœurs, la ligne du score. */
class TextesDuelTest {

    private static String coeurs(double vie) {
        return Coeurs.ecrire(vie, "cœur", "cœurs");
    }

    @Test
    void laVieSeLitEnCoeurs() {
        assertEquals("10 cœurs", coeurs(20));
        assertEquals("4,5 cœurs", coeurs(9));
        assertEquals("4,5 cœurs", coeurs(8.3)); // un demi-cœur entamé est encore affiché
        assertEquals("2 cœurs", coeurs(4));
        assertEquals("1,5 cœur", coeurs(3));
        assertEquals("1 cœur", coeurs(2));
        assertEquals("0,5 cœur", coeurs(0.2));
    }

    @Test
    void laLigneDuScoreDisparaitSansScore() {
        String texte = "Défi\nVos duels : {score}\nAccepter";
        assertEquals("Défi\nVos duels : 3 victoires à 1\nAccepter", Defis.avecScore(texte, "3 victoires à 1"));
        assertEquals("Défi\nAccepter", Defis.avecScore(texte, ""));
    }
}
