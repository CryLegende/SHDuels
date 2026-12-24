package org.Cry_Legende.sHDuels;

import net.kyori.adventure.key.Key;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EquipementTest {

    @Test
    void unNomDEquipementAccepteFaitUnBoutonValide() {
        for (String id : new String[] {"epee", "arc-2", "plein_fer", "v2"}) {
            assertTrue(Equipement.idValide(id), id);
            assertDoesNotThrow(() -> Key.key("shduels", "defi/abc/" + id));
        }
    }

    @Test
    void unNomQuiFeraitPlanterLaFenetreEstRefuse() {
        for (String id : new String[] {"Epee", "épée", "epee et arc", "epee.fer", "", Defis.MIEN}) {
            assertFalse(Equipement.idValide(id), id);
        }
    }

    @Test
    void unNomAvecUnPointEstRefuseEtNommeAuLieuDeSeChargerVide() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("arc:\n  nom: Arc\narc.long:\n  nom: Long\nepee.fer:\n  nom: Fer\nlance.de.joute:\n  nom: Lance\nHache:\n  nom: Hache\n");
        Logger muet = Logger.getAnonymousLogger();
        muet.setLevel(Level.OFF);
        List<String> refuses = new ArrayList<>();
        assertEquals(List.of("arc"), List.copyOf(Equipement.lire(yaml, "", new NamespacedKey("shduels", "pret"), muet, refuses).keySet()));
        assertEquals(List.of("arc.long", "epee.fer", "lance.de.joute", "Hache"), refuses);
    }
}
