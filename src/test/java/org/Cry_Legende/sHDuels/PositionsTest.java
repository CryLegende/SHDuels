package org.Cry_Legende.sHDuels;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PositionsTest {

    @TempDir
    Path dossier;

    private final List<Runnable> plusTard = new ArrayList<>();
    private final UUID joueur = UUID.randomUUID();

    private Positions positions() {
        Logger log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        return new Positions(dossier.resolve("temp_data.yml").toFile(), log, plusTard::add);
    }

    private static DuelManager.PlayerData avant(double x) {
        return new DuelManager.PlayerData(new Location(null, x, 64, 0), List.of(), 4);
    }

    @Test
    void rienNEstEcritSurLeFilDuJeu() {
        Positions positions = positions();
        positions.noter(joueur, avant(10));
        File fichier = dossier.resolve("temp_data.yml").toFile();
        assertFalse(fichier.exists(), "l'écriture attend son tour");
        plusTard.forEach(Runnable::run);
        assertTrue(fichier.exists());
    }

    @Test
    void unePositionNoteeSeRelitApresUnArretBrutal() {
        positions().noter(joueur, avant(10));
        plusTard.forEach(Runnable::run);
        DuelManager.PlayerData relue = positions().de(joueur);
        assertNotNull(relue);
        assertEquals(10, relue.lieu().getX());
        assertEquals(4, relue.absorption());
    }

    @Test
    void laDerniereEcritureGagneEtOublierEfface() {
        Positions positions = positions();
        positions.noter(joueur, avant(10));
        positions.oublier(joueur);
        // À l'arrêt, ce qui attend est écrit d'un coup ; les tâches en retard n'ont plus rien à écrire
        positions.ecrire();
        plusTard.forEach(Runnable::run);
        assertNull(positions().de(joueur));
    }

    @Test
    void unFichierIllisibleEstGardeDeCote() throws Exception {
        Files.writeString(dossier.resolve("temp_data.yml"), "a: [1, 2\nb: 3");
        Positions positions = positions();
        assertNull(positions.de(joueur));
        positions.noter(joueur, avant(10));
        positions.ecrire();
        assertEquals("a: [1, 2\nb: 3", Files.readString(dossier.resolve("temp_data.yml.illisible")));
    }
}
