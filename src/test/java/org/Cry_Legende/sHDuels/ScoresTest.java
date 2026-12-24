package org.Cry_Legende.sHDuels;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Une entrée par paire de joueurs, lue du point de vue de chacun, gardée d'un démarrage à l'autre et oubliée après un délai. */
class ScoresTest {

    private static final UUID A = UUID.fromString("0f000000-0000-3000-8000-000000000001");
    private static final UUID B = UUID.fromString("9a000000-0000-3000-8000-000000000002"); // avant A pour UUID.compareTo (signé)
    private static final UUID C = UUID.fromString("20000000-0000-3000-8000-000000000003");
    private static final LocalDate JOUR = LocalDate.of(2026, 12, 25);

    @TempDir
    Path dossier;

    private Scores scores() {
        Scores scores = new Scores(new File(dossier.toFile(), "scores.yml"), Logger.getLogger("test"));
        scores.lire();
        return scores;
    }

    @Test
    void chacunLitLeScoreDeSonCote() {
        Scores scores = scores();
        assertNull(scores.entre(A, B));
        scores.victoire(A, B, JOUR);
        scores.victoire(B, A, JOUR);
        scores.victoire(A, B, JOUR);
        assertEquals(new Scores.Score(2, 1), scores.entre(A, B));
        assertEquals(new Scores.Score(1, 2), scores.entre(B, A));
        assertNull(scores.entre(A, C));
    }

    @Test
    void leFichierRendLesMemesScores() {
        Scores avant = scores();
        avant.victoire(B, A, JOUR);
        avant.victoire(C, A, JOUR);
        avant.victoire(C, A, JOUR);
        avant.ecrire(null);
        Scores apres = scores();
        assertEquals(new Scores.Score(0, 1), apres.entre(A, B));
        assertEquals(new Scores.Score(2, 0), apres.entre(C, A));
    }

    @Test
    void unePaireSansDuelDepuisLongtempsEstOubliee() throws Exception {
        Scores scores = scores();
        scores.victoire(A, B, JOUR.minusDays(366));
        scores.victoire(A, C, JOUR.minusDays(365));
        scores.ecrire(JOUR.minusDays(365));
        assertNull(scores.entre(A, B));
        assertEquals(new Scores.Score(1, 0), scores.entre(A, C));
        assertFalse(Files.readString(dossier.resolve("scores.yml")).contains(B.toString()));
    }

    @Test
    void unIdentifiantRemplaceDansLeFichierGardeLeBonCote() throws Exception {
        // C et A se sont battus, puis le compte de C devient B : l'ordre de la paire n'est plus le même
        Scores avant = scores();
        avant.victoire(C, A, JOUR);
        avant.ecrire(null);
        Path fichier = dossier.resolve("scores.yml");
        Files.writeString(fichier, Files.readString(fichier).replace(C.toString(), B.toString()));
        assertEquals(new Scores.Score(1, 0), scores().entre(B, A));
    }

    @Test
    void rienNEstEcritSansNouvelleVictoire() {
        scores().ecrire(null);
        assertFalse(Files.exists(dossier.resolve("scores.yml")));
    }
}
