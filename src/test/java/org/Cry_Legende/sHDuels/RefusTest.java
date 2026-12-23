package org.Cry_Legende.sHDuels;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RefusTest {

    private static final List<Map<?, ?>> REGLES = List.of(
        Map.of("placeholder", "%shcombat_en_combat%", "valeurs", List.of("oui"), "message", "refus-en-combat"),
        Map.of("metadonnee", "shparkour.active", "message", "refus-mini-jeu"));

    @Test
    void valeurListeeRefuse() {
        assertEquals("refus-en-combat", Refus.cle(REGLES, p -> "oui", m -> false));
    }

    @Test
    void metadonneePoseeRefuse() {
        assertEquals("refus-mini-jeu", Refus.cle(REGLES, p -> "non", "shparkour.active"::equals));
    }

    @Test
    void autreValeurOuPlaceholderNonResoluAccepte() {
        assertNull(Refus.cle(REGLES, p -> "non", m -> false));
        assertNull(Refus.cle(REGLES, p -> p, m -> false));
        assertNull(Refus.cle(List.of(), p -> "oui", m -> true));
    }
}
