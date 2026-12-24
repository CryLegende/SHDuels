package org.Cry_Legende.sHDuels;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Équipement prêté aux deux joueurs d'un duel : un modèle de la section « equipements » de config.yml. Ses objets sont
 * incassables et portent une marque qui les empêche de sortir du duel (voir {@link Vestiaire} et {@link EcoutePret}).
 *
 * @param armure  casque, plastron, jambières, bottes (null : rien)
 * @param seconde main secondaire (null : rien)
 * @param objets  barre d'action puis inventaire
 */
record Equipement(String id, String nom, ItemStack[] armure, ItemStack seconde, List<ItemStack> objets) {

    private static final String[] ARMURE = {"casque", "plastron", "jambieres", "bottes"};
    /** Ce que le bouton d'une fenêtre et la commande /duel acceptent. */
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]+");
    /** Première case de l'inventaire après la barre d'action, et nombre de cases. */
    private static final int APRES_BARRE = 9;
    private static final int CASES = 36;

    /**
     * Les modèles de la section, dans l'ordre du fichier. Un objet mal écrit est laissé de côté et signalé en console ; un modèle dont le nom
     * ne marche pas dans /duel aussi, et son nom est ajouté à {@code refuses}.
     */
    static Map<String, Equipement> lire(ConfigurationSection section, String mention, NamespacedKey marque, Logger log, List<String> refuses) {
        Map<String, Equipement> modeles = new LinkedHashMap<>();
        if (section == null) {
            return modeles;
        }
        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            // « epee.fer: » se lit comme une section « fer » dans « epee » : une section dans un modèle est un nom écrit avec un point
            List<String> avecPoint = s.getKeys(true).stream()
                .filter(cle -> s.isConfigurationSection(cle) && aDesValeurs(s.getConfigurationSection(cle))).map(cle -> id + "." + cle).toList();
            avecPoint.forEach(nom -> refuser(nom, log, refuses));
            if (!avecPoint.isEmpty() && !aDesValeurs(s)) {
                continue;
            }
            if (!idValide(id)) {
                refuser(id, log, refuses);
                continue;
            }
            String ou = "config.yml, equipements." + id;
            ItemStack[] armure = new ItemStack[ARMURE.length];
            for (int i = 0; i < ARMURE.length; i++) {
                armure[i] = marquer(objet(s.getString(ARMURE[i]), log, ou + "." + ARMURE[i]), mention, marque);
            }
            List<ItemStack> objets = new ArrayList<>();
            for (String ligne : s.getStringList("objets")) {
                ItemStack o = marquer(objet(ligne, log, ou + ".objets"), mention, marque);
                if (o != null) {
                    objets.add(o);
                }
            }
            ItemStack seconde = marquer(objet(s.getString("main-secondaire"), log, ou + ".main-secondaire"), mention, marque);
            modeles.put(id, new Equipement(id, s.getString("nom", id), armure, seconde, List.copyOf(objets)));
        }
        return modeles;
    }

    /** Vrai si la section contient autre chose que des sections. */
    private static boolean aDesValeurs(ConfigurationSection s) {
        return s.getKeys(false).stream().anyMatch(cle -> !s.isConfigurationSection(cle));
    }

    private static void refuser(String nom, Logger log, List<String> refuses) {
        refuses.add(nom);
        log.warning("config.yml, equipements." + nom + " : ce nom ne marche pas dans /duel, équipement laissé de côté. Lettres minuscules sans accent, "
            + "chiffres, « - » et « _ », ni espace ni point ; « " + Defis.MIEN + " » est réservé.");
    }

    static boolean idValide(String id) {
        return ID.matcher(id).matches() && !id.equals(Defis.MIEN);
    }

    /** « diamond_sword sharpness:1 », « golden_apple 6 » : nom du jeu, puis quantité et enchantements. Null si vide ou inconnu. */
    static ItemStack objet(String ligne, Logger log, String ou) {
        if (ligne == null || ligne.isBlank()) {
            return null;
        }
        String[] mots = ligne.trim().split("\\s+");
        Material matiere = NomsJeu.materiau(mots[0], log, ou);
        if (matiere == null || matiere.isAir() || !matiere.isItem()) {
            return null;
        }
        ItemStack o = new ItemStack(matiere);
        for (int i = 1; i < mots.length; i++) {
            int coupe = mots[i].lastIndexOf(':');
            int nombre = nombre(mots[i].substring(coupe + 1));
            Enchantment enchantement = coupe > 0 ? NomsJeu.enchantement(mots[i].substring(0, coupe), log, ou) : null;
            if (nombre < 1) {
                log.warning(ou + " : « " + mots[i] + " » n'est ni une quantité ni un enchantement (exemple : sharpness:1), ignoré.");
            } else if (coupe <= 0) {
                o.setAmount(Math.min(nombre, o.getMaxStackSize()));
            } else if (enchantement != null) {
                o.addUnsafeEnchantment(enchantement, nombre);
            }
        }
        return o;
    }

    private static int nombre(String texte) {
        try {
            return Integer.parseInt(texte);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static ItemStack marquer(ItemStack o, String mention, NamespacedKey marque) {
        if (o == null) {
            return null;
        }
        // Une potion bue ou un ragoût mangé ne laisse ni fiole ni bol : ils ne seraient pas marqués
        o.unsetData(DataComponentTypes.USE_REMAINDER);
        o.editMeta(meta -> {
            meta.setUnbreakable(true);
            if (!mention.isBlank()) {
                meta.lore(List.of(Couleurs.composant(mention)));
            }
            meta.getPersistentDataContainer().set(marque, PersistentDataType.BYTE, (byte) 1);
        });
        return o;
    }

    /** Pose l'équipement dans un inventaire vide (une case déjà prise, comme celle des pages, est sautée). */
    void poser(PlayerInventory inventaire) {
        inventaire.setHelmet(copie(armure[0]));
        inventaire.setChestplate(copie(armure[1]));
        inventaire.setLeggings(copie(armure[2]));
        inventaire.setBoots(copie(armure[3]));
        inventaire.setItemInOffHand(copie(seconde));
        int case_ = 0;
        for (ItemStack o : objets) {
            while (case_ < CASES && case_ >= APRES_BARRE && !vide(inventaire.getItem(case_))) {
                case_++;
            }
            if (case_ >= CASES) {
                return;
            }
            inventaire.setItem(case_++, copie(o));
        }
        inventaire.setHeldItemSlot(0);
    }

    /** Ce que contient l'équipement, une ligne par objet, dans la langue du client. */
    List<Component> contenu() {
        List<Component> lignes = new ArrayList<>();
        for (ItemStack o : objets) {
            lignes.add(ligne(o));
        }
        if (!vide(seconde)) {
            lignes.add(ligne(seconde));
        }
        for (ItemStack o : armure) {
            if (!vide(o)) {
                lignes.add(ligne(o));
            }
        }
        return lignes;
    }

    private static Component ligne(ItemStack o) {
        Component texte = Component.translatable(o.getType().translationKey());
        if (o.getAmount() > 1) {
            texte = texte.append(Component.text(" ×" + o.getAmount()));
        }
        for (Map.Entry<Enchantment, Integer> e : o.getEnchantments().entrySet()) {
            texte = texte.append(Component.text(", ")).append(e.getKey().displayName(e.getValue()).color(null));
        }
        return texte;
    }

    private static ItemStack copie(ItemStack o) {
        return o == null ? null : o.clone();
    }

    static boolean vide(ItemStack o) {
        return o == null || o.isEmpty();
    }
}
