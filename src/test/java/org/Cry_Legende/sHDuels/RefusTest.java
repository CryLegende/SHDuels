package org.Cry_Legende.sHDuels;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RefusTest {

    private static final List<Map<?, ?>> REGLES = List.of(
        Map.of("placeholder", "%shcombat_en_combat%", "valeurs", List.of("oui"), "message", "refus-en-combat"));

    @Test
    void valeurListeeRefuse() {
        assertEquals("refus-en-combat", Refus.cle(REGLES, p -> "oui"));
    }

    @Test
    void autreValeurOuPlaceholderNonResoluAccepte() {
        assertNull(Refus.cle(REGLES, p -> "non"));
        assertNull(Refus.cle(REGLES, p -> p));
        assertNull(Refus.cle(List.of(), p -> "oui"));
    }
}
