package org.Cry_Legende.sHDuels;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/**
 * Textes de messages.yml en codes de couleur « &amp; » (couleurs, gras, italique...) : mise en forme et conversion
 * en composants. Les textes circulent en codes « § » (une fois traduits à la lecture du fichier) et deviennent des
 * composants au dernier moment.
 */
public final class Couleurs {

    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.legacySection();
    private static final String CODES = "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx";

    private Couleurs() {
    }

    /** « &amp; » suivi d'un code de couleur ou de style devient « § ». */
    public static String sections(String texte) {
        if (texte == null) {
            return "";
        }
        char[] lettres = texte.toCharArray();
        for (int i = 0; i < lettres.length - 1; i++) {
            if (lettres[i] == '&' && CODES.indexOf(lettres[i + 1]) > -1) {
                lettres[i] = '§';
                lettres[i + 1] = Character.toLowerCase(lettres[i + 1]);
            }
        }
        return new String(lettres);
    }

    /** Composant d'un texte en codes « § » (titre, barre d'action, annonce). */
    public static Component composant(String texteSections) {
        return SECTION.deserialize(texteSections == null ? "" : texteSections);
    }
}
