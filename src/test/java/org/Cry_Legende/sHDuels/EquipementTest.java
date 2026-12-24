package org.Cry_Legende.sHDuels;

import net.kyori.adventure.key.Key;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EquipementTest {

    @Test
    void unNomDEquipementAccepteFaitUnBoutonValide() {
        for (String id : new String[] {"epee", "arc-2", "plein_fer", "v1.2"}) {
            assertTrue(Equipement.idValide(id), id);
            assertDoesNotThrow(() -> Key.key("shduels", "defi/abc/" + id));
        }
    }

    @Test
    void unNomQuiFeraitPlanterLaFenetreEstRefuse() {
        for (String id : new String[] {"Epee", "épée", "epee et arc", "", Defis.MIEN}) {
            assertFalse(Equipement.idValide(id), id);
        }
    }
}
