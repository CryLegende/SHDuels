package org.Cry_Legende.sHDuels;

import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.DialogBlindness;
import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.Socle;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class SHDuels extends JavaPlugin {

    /** Sections de config.yml qui sont des données ou des listes propres au serveur : le jar n'y ajoute rien. */
    private static final String[] CONTENUS_CONFIG = {"arena", "equipements"};

    private volatile YamlConfiguration config;
    private volatile YamlConfiguration messages;
    private DuelManager duelManager;
    private AdminCommand admin;
    private Vestiaire vestiaire;
    private Positions positions;
    private Scores scores;
    private Defis defis;
    private DialogBlindness aveuglement;
    /** Retire l'extension de PlaceholderAPI ; rien sans lui. */
    private Runnable retirerVariables = () -> { };
    private volatile Map<String, Equipement> equipements = Map.of();
    private volatile List<String> equipementsRefuses = List.of();

    @Override
    public void onEnable() {
        Socle.demarrer(this);
        config = lireConfigAuDemarrage();
        messages = lireMessagesAuDemarrage();

        PluginManager pm = getServer().getPluginManager();
        Pages pages = pm.isPluginEnabled("SHInventoryPages") ? LienPages.ouvrir() : Pages.AUCUNE;
        vestiaire = new Vestiaire(this, pages);
        lireEquipements();
        positions = new Positions(new File(getDataFolder(), "temp_data.yml"), getLogger(), this::horsDuJeu);
        scores = new Scores(new File(getDataFolder(), "scores.yml"), getLogger());
        scores.lire();
        duelManager = new DuelManager(this, vestiaire, positions);
        pm.registerEvents(duelManager, this);

        aveuglement = new DialogBlindness(this, getConfig().getBoolean("dialogues.aveugler", true));
        defis = new Defis(this, duelManager, aveuglement);
        pm.registerEvents(defis, this);
        if (pm.isPluginEnabled("PlaceholderAPI")) {
            Variables variables = new Variables(this);
            variables.register();
            retirerVariables = variables::unregister;
        }
        pm.registerEvents(new EcoutePret(this, duelManager, vestiaire, pages), this);
        CommandDuel duel = new CommandDuel(this, defis);
        getCommand("duel").setExecutor(duel);
        getCommand("duel").setTabCompleter(duel);
        admin = new AdminCommand(this, duelManager);
        getCommand("shduels").setExecutor(admin);
        getCommand("shduels").setTabCompleter(admin);
        pm.registerEvents(new PlayerJoinListener(this, duelManager, vestiaire, positions), this);
        getServer().getScheduler().runTaskTimer(this, vestiaire::ranger, 10L, 10L);
        // Plugin rechargé serveur allumé : un joueur déjà là peut avoir un inventaire à reprendre
        getServer().getOnlinePlayers().forEach(vestiaire::verifier);

        getLogger().info("SHDuels a été activé !");
    }

    @Override
    public void onDisable() {
        retirerVariables.run();
        if (duelManager != null) {
            duelManager.forceEndAllDuels();
        }
        if (positions != null) {
            positions.ecrire();
        }
        if (scores != null) {
            ecrireScores();
        }
        if (aveuglement != null) {
            aveuglement.shutdown();
        }
        getLogger().info("SHDuels a été désactivé !");
    }

    /** Écriture d'un fichier hors du fil du jeu ; rien à l'arrêt, {@link #onDisable} écrit lui-même ce qui attend. */
    private void horsDuJeu(Runnable tache) {
        if (isEnabled()) {
            getServer().getAsyncScheduler().runNow(this, t -> tache.run());
        }
    }

    /** Texte de messages.yml, couleurs déjà traduites ; vide si la clé n'existe ni sur le serveur ni dans le jar. */
    String texte(String cle) {
        return messages.getString(cle, "");
    }

    /** Équipements prêtés de config.yml, dans l'ordre du fichier. */
    Map<String, Equipement> equipements() {
        return equipements;
    }

    /** Équipements de config.yml laissés de côté à la dernière lecture : leur nom ne marche pas dans /duel. */
    List<String> equipementsRefuses() {
        return equipementsRefuses;
    }

    Defis defis() {
        return defis;
    }

    /** Victoires entre deux joueurs. */
    Scores scores() {
        return scores;
    }

    /** Un duel a un gagnant : le score de cette paire change, et s'écrit hors du fil principal. */
    void compterVictoire(UUID gagnant, UUID perdant) {
        scores.victoire(gagnant, perdant, LocalDate.now());
        horsDuJeu(this::ecrireScores);
    }

    private void ecrireScores() {
        int jours = getConfig().getInt("scores.oubli-jours", 365);
        scores.ecrire(jours > 0 ? LocalDate.now().minusDays(jours) : null);
    }

    /** Relit les équipements prêtés et les objets d'interface. Sans section « equipements » sur le serveur, celle du jar. */
    private void lireEquipements() {
        FileConfiguration lue = getConfig();
        ConfigurationSection section = lue.isSet("equipements") || lue.getDefaults() == null
            ? lue.getConfigurationSection("equipements") : lue.getDefaults().getConfigurationSection("equipements");
        List<String> refuses = new ArrayList<>();
        equipements = Equipement.lire(section, texte("pret.mention"), vestiaire.marque(), getLogger(), refuses);
        equipementsRefuses = List.copyOf(refuses);
        vestiaire.interfaces(lue.getStringList("objets-interface"));
    }

    /** Commande d'administration, aussi appelée par la forme historique /duel admin. */
    AdminCommand admin() {
        return admin;
    }

    // ------------------------------------------------------------------ fichiers

    /** Réglages de config.yml, complétés par les options nouvelles du jar. */
    @Override
    public FileConfiguration getConfig() {
        return config;
    }

    /**
     * Relit config.yml et messages.yml. Renvoie null si tout est lu, sinon « fichier : erreur » : l'ancienne configuration reste alors
     * en mémoire. Les données (temp_data.yml, scores.yml) ne sont pas relues.
     */
    String reloadAll() {
        YamlConfiguration newConfig;
        try {
            newConfig = lireConfig();
        } catch (IOException | InvalidConfigurationException e) {
            return "config.yml : " + erreur(e);
        }
        YamlConfiguration loadedMessages;
        try {
            loadedMessages = traduire(FichierConfig.charger(this, "messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            return "messages.yml : " + erreur(e);
        }
        config = newConfig;
        messages = loadedMessages;
        lireEquipements();
        aveuglement.setEnabled(newConfig.getBoolean("dialogues.aveugler", true));
        return null;
    }

    /**
     * Écrit une position de départ de l'arène dans config.yml, relu juste avant : une correction faite à la main depuis le dernier
     * rechargement reste, et un fichier illisible n'est pas écrasé. Renvoie null, ou « fichier : erreur ».
     */
    String poserPosition(String chemin, Location lieu) {
        try {
            YamlConfiguration fichier = lireConfig();
            fichier.set(chemin, lieu);
            fichier.save(new File(getDataFolder(), "config.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            return "config.yml : " + erreur(e);
        }
        getConfig().set(chemin, lieu);
        return null;
    }

    /** Lit config.yml. Une position de l'arène qui ne se relit pas (monde non chargé) garde sa valeur en mémoire. */
    private YamlConfiguration lireConfig() throws IOException, InvalidConfigurationException {
        YamlConfiguration lue = FichierConfig.charger(this, "config.yml", CONTENUS_CONFIG);
        for (String chemin : new String[] {"arena.pos1", "arena.pos2"}) {
            Location connue = config == null ? null : config.getLocation(chemin);
            if (connue != null && lue.getLocation(chemin) == null) {
                lue.set(chemin, connue);
            }
        }
        return lue;
    }

    /** L'erreur sans le nom du fichier, que l'appelant écrit déjà. */
    private static String erreur(Exception e) {
        return e.getCause() instanceof InvalidConfigurationException cause ? cause.getMessage() : e.getMessage();
    }

    private YamlConfiguration lireConfigAuDemarrage() {
        try {
            return lireConfig();
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe(e.getMessage() + ". Les valeurs livrées avec le plugin sont utilisées.");
            YamlConfiguration vide = new YamlConfiguration();
            vide.setDefaults(duJar("config.yml"));
            return vide;
        }
    }

    private YamlConfiguration lireMessagesAuDemarrage() {
        try {
            return traduire(FichierConfig.charger(this, "messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe(e.getMessage() + ". Les textes livrés avec le plugin sont utilisés.");
            return traduire(duJar("messages.yml"));
        }
    }

    private YamlConfiguration duJar(String nom) {
        InputStream livre = getResource(nom);
        return livre == null ? new YamlConfiguration() : YamlConfiguration.loadConfiguration(new InputStreamReader(livre, StandardCharsets.UTF_8));
    }

    /** Couleurs traduites une fois pour toutes, y compris dans les textes du jar que le fichier du serveur n'a pas. */
    private static YamlConfiguration traduire(YamlConfiguration textes) {
        if (textes.getDefaults() != null) {
            for (String cle : textes.getDefaults().getKeys(true)) {
                if (!textes.isSet(cle) && textes.getDefaults().isString(cle)) {
                    textes.set(cle, textes.getDefaults().getString(cle));
                }
            }
        }
        for (String cle : textes.getKeys(true)) {
            if (textes.isString(cle)) {
                textes.set(cle, Couleurs.codes(textes.getString(cle)));
            }
        }
        return textes;
    }
}
