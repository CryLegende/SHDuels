package org.Cry_Legende.sHDuels;

import org.Cry_Legende.socle.DialogBlindness;
import org.Cry_Legende.socle.FichierConfig;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.PluginManager;
import org.bukkit.potion.PotionEffect;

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
import java.util.logging.Level;

public class SHDuels extends JavaPlugin {

    /** Sections de config.yml qui sont des données ou des listes propres au serveur : le jar n'y ajoute rien. */
    private static final String[] CONTENUS_CONFIG = {"arena", "equipements"};

    private volatile YamlConfiguration config;
    private volatile FileConfiguration messages;
    // Positions d'avant-duel : lues et écrites par les commandes, les tâches et les connexions, toujours sous ce verrou
    private final Object tempVerrou = new Object();
    private FileConfiguration tempData;
    private File tempDataFile;
    private DuelManager duelManager;
    private AdminCommand admin;
    private Vestiaire vestiaire;
    private Scores scores;
    private Defis defis;
    private DialogBlindness aveuglement;
    private volatile Map<String, Equipement> equipements = Map.of();

    @Override
    public void onEnable() {
        // Permissions du plugin.yml : un chargement à chaud ne les enregistre pas toujours
        PluginManager pm = getServer().getPluginManager();
        for (Permission permission : getPluginMeta().getPermissions()) {
            if (pm.getPermission(permission.getName()) == null) {
                pm.addPermission(permission);
            }
        }
        config = loadConfigFile();
        reloadMessages(); // Charge et traduit les messages
        // temp_data.yml (et config.yml) sont lus à la première utilisation : les mondes chargés après onEnable (PhantomWorlds)
        // sont alors connus, sinon leurs positions seraient lues nulles puis effacées à la prochaine écriture.

        Pages pages = getServer().getPluginManager().isPluginEnabled("SHInventoryPages") ? LienPages.ouvrir() : Pages.AUCUNE;
        vestiaire = new Vestiaire(this, pages);
        lireEquipements();
        scores = new Scores(new File(getDataFolder(), "scores.yml"), getLogger());
        scores.lire();
        duelManager = new DuelManager(this, vestiaire);
        // Enregistre DuelManager UNE SEULE FOIS
        getServer().getPluginManager().registerEvents(duelManager, this);

        aveuglement = new DialogBlindness(this, getConfig().getBoolean("dialogues.aveugler", true));
        defis = new Defis(this, duelManager, aveuglement);
        pm.registerEvents(defis, this);
        if (pm.isPluginEnabled("PlaceholderAPI")) {
            new Variables(this).register();
        }
        pm.registerEvents(new EcoutePret(this, duelManager, vestiaire, pages), this);
        CommandDuel duel = new CommandDuel(this, defis);
        getCommand("duel").setExecutor(duel);
        getCommand("duel").setTabCompleter(duel);
        admin = new AdminCommand(this, duelManager);
        PluginCommand adminCommand = getCommand("shduels");
        if (adminCommand != null) {
            adminCommand.setExecutor(admin);
            adminCommand.setTabCompleter(admin);
        }
        pm.registerEvents(new PlayerJoinListener(this, vestiaire), this);
        getServer().getScheduler().runTaskTimer(this, vestiaire::ranger, 10L, 10L);
        // Plugin rechargé serveur allumé : un joueur déjà là peut avoir un inventaire à reprendre
        getServer().getOnlinePlayers().forEach(vestiaire::verifier);

        getLogger().info("SHDuels a été activé !");
    }

    /** Texte de messages.yml, couleurs déjà traduites ; vide si la clé n'existe ni sur le serveur ni dans le jar. */
    String texte(String cle) {
        return getMessages().getString(cle, "");
    }

    /** Équipements prêtés de config.yml, dans l'ordre du fichier. */
    Map<String, Equipement> equipements() {
        return equipements;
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
        getServer().getAsyncScheduler().runNow(this, t -> ecrireScores());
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
        equipements = Equipement.lire(section, texte("pret.mention"), vestiaire.marque(), getLogger());
        vestiaire.interfaces(lue.getStringList("objets-interface"));
    }

    /** Commande d'administration, aussi appelée par la forme historique /duel admin. */
    AdminCommand admin() {
        return admin;
    }

    /**
     * Relit config.yml et messages.yml. Renvoie null si tout est lu, sinon « fichier : erreur » : l'ancienne
     * configuration reste alors en mémoire. temp_data.yml (données) n'est pas relu. Les positions de l'arène sont
     * des données écrites par les commandes : une position qui ne se relit plus (monde non chargé) garde sa valeur en mémoire.
     */
    String reloadAll() {
        YamlConfiguration newConfig;
        try {
            newConfig = FichierConfig.charger(this, "config.yml", CONTENUS_CONFIG);
        } catch (IOException | InvalidConfigurationException e) {
            return "config.yml : " + describe(e);
        }
        FileConfiguration loadedMessages;
        try {
            loadedMessages = readMessages(true);
        } catch (IOException | InvalidConfigurationException e) {
            return "messages.yml : " + describe(e);
        }
        Location pos1 = getConfig().getLocation("arena.pos1");
        Location pos2 = getConfig().getLocation("arena.pos2");
        if (pos1 != null && newConfig.getLocation("arena.pos1") == null) {
            newConfig.set("arena.pos1", pos1);
        }
        if (pos2 != null && newConfig.getLocation("arena.pos2") == null) {
            newConfig.set("arena.pos2", pos2);
        }
        config = newConfig;
        messages = loadedMessages;
        lireEquipements();
        aveuglement.setEnabled(newConfig.getBoolean("dialogues.aveugler", true));
        return null;
    }

    private static String describe(Exception e) {
        // FichierConfig met le nom du fichier devant l'erreur : l'erreur d'origine est dans la cause
        Throwable shown = e.getCause() instanceof InvalidConfigurationException cause ? cause : e;
        String text = shown.getMessage() == null ? shown.getClass().getSimpleName() : shown.getMessage();
        text = text.replaceAll("\\s*\\R\\s*", " ").trim();
        return text.length() > 240 ? text.substring(0, 240) + "..." : text;
    }

    /** Réglages de config.yml, complétés par les options nouvelles du jar. Écrits par saveConfig() (positions de l'arène). */
    @Override
    public FileConfiguration getConfig() {
        if (config == null) {
            config = loadConfigFile();
        }
        return config;
    }

    /**
     * Lit config.yml, complété par les options nouvelles du jar. Illisible : fichier vide, les valeurs du jar
     * s'appliquent.
     */
    private YamlConfiguration loadConfigFile() {
        try {
            return FichierConfig.charger(this, "config.yml", CONTENUS_CONFIG);
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().log(Level.SEVERE, "config.yml illisible, valeurs du jar utilisées : " + describe(e));
            YamlConfiguration empty = new YamlConfiguration();
            InputStream bundled = getResource("config.yml");
            if (bundled != null) {
                empty.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(bundled, StandardCharsets.UTF_8)));
            }
            return empty;
        }
    }

    @Override
    public void onDisable() {
        // Logique pour terminer proprement les duels en cours si nécessaire
        if (duelManager != null) {
            duelManager.forceEndAllDuels(); // Ajoute cette méthode à DuelManager
        }
        if (scores != null) {
            ecrireScores();
        }
        if (aveuglement != null) {
            aveuglement.shutdown();
        }
        // Ni saveConfig() ni saveTempData() ici : chaque modification est déjà écrite sur le moment, et réécrire à l'arrêt
        // effacerait les positions dont le monde n'est pas chargé.
        getLogger().info("SHDuels a été désactivé !");
    }

    public FileConfiguration getMessages() {
        if (messages == null) {
            reloadMessages();
        }
        return messages;
    }

    // Pas besoin de cette méthode statique si tu traduis à la volée ou au chargement
    // public static String translateColors(String message) {
    // return ChatColor.translateAlternateColorCodes('&', message);
    // }

    public void reloadMessages() {
        try {
            messages = readMessages(false);
        } catch (IOException | InvalidConfigurationException e) {
            // pas atteint : la lecture souple ne lève rien
            getLogger().log(Level.SEVERE, "messages.yml illisible : " + e.getMessage());
        }
    }

    /**
     * Lit messages.yml (strict : une erreur de syntaxe est levée) avec les clés absentes complétées par celles du jar,
     * puis traduit les couleurs une fois pour toutes pour ne pas avoir à le faire à chaque get.
     */
    private FileConfiguration readMessages(boolean strict) throws IOException, InvalidConfigurationException {
        YamlConfiguration loaded;
        try {
            // Les clés nouvelles du jar sont ajoutées au fichier du serveur, avec leurs commentaires
            loaded = FichierConfig.charger(this, "messages.yml");
        } catch (IOException | InvalidConfigurationException e) {
            if (strict) {
                throw e;
            }
            getLogger().log(Level.SEVERE, "messages.yml illisible, textes du jar utilisés : " + describe(e));
            loaded = new YamlConfiguration();
        }
        // Une clé qui manque encore au fichier (fichier illisible ou non réécrit) prend le texte du jar
        InputStream bundled = getResource("messages.yml");
        if (bundled != null) {
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(new InputStreamReader(bundled, StandardCharsets.UTF_8));
            for (String key : defaults.getKeys(true)) {
                if (!defaults.isConfigurationSection(key) && !loaded.contains(key, true)) {
                    loaded.set(key, defaults.get(key));
                }
            }
        }
        for (String key : loaded.getKeys(true)) {
            if (loaded.isString(key)) {
                loaded.set(key, Couleurs.sections(loaded.getString(key)));
            }
        }
        return loaded;
    }

    // loadMessages() n'est plus nécessaire si reloadMessages fait le travail.

    /** Position et potions d'un joueur avant son duel (null s'il n'en a pas, ou si son monde n'est pas chargé). */
    DuelManager.PlayerData saved(UUID id) {
        synchronized (tempVerrou) {
            Location where = tempData().getLocation(id + ".originalLocation");
            if (where == null) {
                return null;
            }
            List<PotionEffect> effects = new ArrayList<>();
            for (Object o : tempData().getList(id + ".effets", List.of())) {
                if (o instanceof PotionEffect effect) {
                    effects.add(effect);
                }
            }
            return new DuelManager.PlayerData(where, effects, tempData().getDouble(id + ".absorption"));
        }
    }

    /** Note ce qu'un joueur a en entrant (en mémoire ; {@link #saveTempData()} l'écrit). */
    void remember(UUID id, DuelManager.PlayerData data) {
        synchronized (tempVerrou) {
            tempData().set(id + ".originalLocation", data.lieu());
            tempData().set(id + ".effets", data.effets().isEmpty() ? null : List.copyOf(data.effets()));
            tempData().set(id + ".absorption", data.absorption() > 0 ? data.absorption() : null);
        }
    }

    /** Efface la position d'avant-duel d'un joueur et écrit le fichier, s'il y en avait une. */
    public void forgetLocation(UUID id) {
        synchronized (tempVerrou) {
            if (tempData().contains(id.toString())) {
                tempData().set(id.toString(), null);
                saveTempData();
            }
        }
    }

    private FileConfiguration tempData() {
        if (tempData == null) {
            tempDataFile = new File(getDataFolder(), "temp_data.yml");
            if (!tempDataFile.exists()) {
                try {
                    tempDataFile.createNewFile();
                } catch (IOException e) {
                    getLogger().log(Level.SEVERE, "Could not create temp_data.yml", e);
                }
            }
            tempData = YamlConfiguration.loadConfiguration(tempDataFile);
        }
        return tempData;
    }

    /** Écrit temp_data.yml tout de suite : un duel interrompu par un arrêt brutal doit retrouver ses positions. */
    public void saveTempData() {
        synchronized (tempVerrou) {
            if (tempData == null) {
                return;
            }
            try {
                tempData.save(tempDataFile);
            } catch (IOException ex) {
                getLogger().log(Level.SEVERE, "Could not save temp_data.yml to " + tempDataFile, ex);
            }
        }
    }
}