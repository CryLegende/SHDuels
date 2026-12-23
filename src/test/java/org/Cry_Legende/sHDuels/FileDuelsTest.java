package org.Cry_Legende.sHDuels;

import org.Cry_Legende.sHDuels.FileDuels.Rencontre;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class FileDuelsTest {

    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID C = new UUID(0, 3);
    private static final UUID D = new UUID(0, 4);

    private final FileDuels file = new FileDuels();

    @Test
    void ordreArriveePlacesEtRetrait() {
        Rencontre un = new Rencontre(A, "Ana", B, "Bob", "mien");
        Rencontre deux = new Rencontre(C, "Cle", D, "Dan", "epee");
        assertNull(file.premiere());
        assertEquals(1, file.ajouter(un));
        assertEquals(2, file.ajouter(deux));
        assertSame(un, file.premiere());
        assertSame(deux, file.de(D));
        assertNull(file.de(new UUID(0, 9)));

        assertEquals(1, file.retirer(un), "rend la place qu'il avait : les suivants à partir de là ont avancé");
        assertEquals(0, file.retirer(un), "déjà parti");
        assertEquals(List.of(deux), file.liste());
        assertSame(deux, file.premiere());
    }

    @Test
    void retireCetteRencontreEtPasUneAutreDesMemesJoueurs() {
        Rencontre ancienne = new Rencontre(A, "Ana", B, "Bob", "mien");
        Rencontre nouvelle = new Rencontre(A, "Ana", B, "Bob", "mien");
        file.ajouter(nouvelle);
        assertEquals(0, file.retirer(ancienne), "l'attente trop longue de la première ne retire pas la seconde");
        assertEquals(1, file.taille());
    }

    @Test
    void chacunVoitSonAdversaire() {
        Rencontre r = new Rencontre(A, "Ana", B, "Bob", "mien");
        assertEquals("Bob", r.nomAutre(A));
        assertEquals("Ana", r.nomAutre(B));
        assertEquals(B, r.autre(A));
    }
}
