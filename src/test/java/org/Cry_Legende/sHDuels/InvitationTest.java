package org.Cry_Legende.sHDuels;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** L'expiration d'une invitation ne doit jamais retirer une invitation plus récente au même joueur. */
class InvitationTest {

    @Test
    void deuxInvitationsAuMemeJoueurSontDistinctes() throws Exception {
        Class<?> type = Class.forName("org.Cry_Legende.sHDuels.CommandDuel$Invitation");
        Constructor<?> constructor = type.getDeclaredConstructor(UUID.class);
        constructor.setAccessible(true);
        UUID invite = UUID.randomUUID();
        UUID inviteur = UUID.randomUUID();
        Object premiere = constructor.newInstance(invite);
        Object seconde = constructor.newInstance(invite);
        assertNotEquals(premiere, seconde);

        ConcurrentMap<UUID, Object> invitations = new ConcurrentHashMap<>();
        invitations.put(inviteur, premiere);
        invitations.remove(inviteur); // acceptée
        invitations.put(inviteur, seconde); // nouvelle invitation au même joueur
        assertFalse(invitations.remove(inviteur, premiere), "l'expiration de la première ne touche pas la seconde");
        assertTrue(invitations.containsKey(inviteur));
        assertTrue(invitations.remove(inviteur, seconde));
    }
}
