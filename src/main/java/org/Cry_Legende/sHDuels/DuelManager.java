package org.Cry_Legende.sHDuels;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.util.Ticks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public class DuelManager implements Listener {

    /**
     * Métadonnée posée sur les deux duellistes, du compte à rebours à leur retour : les autres plugins y lisent qu'un joueur est en duel.
     * Le serveur la garde d'une connexion à l'autre : elle est retirée aussi au départ du joueur.
     */
    static final String EN_DUEL = "shduels.active";

    /** Amplificateur de saut qui cloue au sol pendant le compte à rebours et la fin du duel. */
    private static final int SAUT_BLOQUE = 128;

    private final SHDuels plugin;
    private final Vestiaire vestiaire;
    // Les événements (dégâts, commandes, départs) arrivent de plusieurs fils et les tâches sur le fil principal :
    // l'état du duel est volatile et ses changements (début, fin) se décident sous ce verrou.
    private final Object verrou = new Object();
    private final Map<UUID, PlayerData> playerDataMap = new ConcurrentHashMap<>(); // Stocke les données des joueurs avant le duel
    private volatile DuelState duelState = DuelState.NONE;
    private volatile Player player1; // Participant 1
    private volatile Player player2; // Participant 2
    private volatile String equipement = Defis.MIEN; // Équipement du duel : celui de chacun, ou un modèle prêté
    private volatile boolean revanche; // Le duel est allé au combat et s'est fini sans départ : une revanche a un sens
    private volatile BukkitTask duelTimeoutTask; // Tâche pour la durée maximale du duel
    private volatile BukkitTask actionbarTask; // Tâche pour l'actionbar

    DuelManager(SHDuels plugin, Vestiaire vestiaire) {
        this.plugin = plugin;
        this.vestiaire = vestiaire;
    }

    /** Vrai quand aucun duel n'est en préparation, en cours ou en fin. */
    public boolean isIdle() {
        return duelState == DuelState.NONE;
    }

    /** Vrai si ce joueur est l'un des deux duellistes, du compte à rebours au retour. */
    boolean seBat(Player player) {
        return duelState != DuelState.NONE && (player.equals(player1) || player.equals(player2));
    }

    /** Clé du texte de l'état du duel dans messages.yml (etat-aucun, etat-preparation, etat-en-cours, etat-fin). */
    public String stateKey() {
        return switch (duelState) {
            case NONE -> "aucun";
            case PREPARATION -> "preparation";
            case DUELING -> "en-cours";
            case END -> "fin";
        };
    }

    /** Les duellistes du duel en cours (vide s'il n'y en a pas). */
    public List<Player> duelists() {
        List<Player> list = new java.util.ArrayList<>();
        if (duelState != DuelState.NONE) {
            if (player1 != null) list.add(player1);
            if (player2 != null) list.add(player2);
        }
        return list;
    }

    private void refuseDuelEnCours(Player p1, Player p2) {
        String alreadyInProgressMsg = plugin.getMessages().getString("duel-already-in-progress");
        if (p1 != null && p1.isOnline()) p1.sendMessage(alreadyInProgressMsg);
        if (p2 != null && p2.isOnline()) p2.sendMessage(alreadyInProgressMsg);
    }

    /** @param choix {@link Defis#MIEN} ou un modèle de la section « equipements » de config.yml */
    void startDuel(Player p1, Player p2, String choix) {
        if (duelState != DuelState.NONE) {
            refuseDuelEnCours(p1, p2);
            return;
        }

        Equipement prete = choix.equals(Defis.MIEN) ? null : plugin.equipements().get(choix);
        if (prete == null && !choix.equals(Defis.MIEN)) {
            // Modèle retiré de config.yml depuis le défi
            dire(p1, "pret.impossible");
            dire(p2, "pret.impossible");
            return;
        }
        if (prete != null) {
            for (Player p : List.of(p1, p2)) {
                if (!vestiaire.libre(p)) {
                    String refus = plugin.texte("refus-inventaire").replace("{player}", p.getName());
                    p1.sendMessage(refus);
                    p2.sendMessage(refus);
                    return;
                }
            }
        }

        Location arenaPos1 = plugin.getConfig().getLocation("arena.pos1");
        Location arenaPos2 = plugin.getConfig().getLocation("arena.pos2");

        if (arenaPos1 == null || arenaPos1.getWorld() == null) {
            plugin.getLogger().severe("Position 1 de l'arène non configurée ou son monde n'est pas chargé. Impossible de démarrer le duel.");
            String errorMsg = plugin.getMessages().getString("error.arena-pos1-invalid");
            if (p1 != null && p1.isOnline()) p1.sendMessage(errorMsg);
            if (p2 != null && p2.isOnline()) p2.sendMessage(errorMsg);
            return;
        }
        if (arenaPos2 == null || arenaPos2.getWorld() == null) {
            plugin.getLogger().severe("Position 2 de l'arène non configurée ou son monde n'est pas chargé. Impossible de démarrer le duel.");
            String errorMsg = plugin.getMessages().getString("error.arena-pos2-invalid");
            if (p1 != null && p1.isOnline()) p1.sendMessage(errorMsg);
            if (p2 != null && p2.isOnline()) p2.sendMessage(errorMsg);
            return;
        }

        // L'arène est prise ici, d'un coup : deux défis acceptés en même temps ne lancent pas deux duels
        synchronized (verrou) {
            if (duelState != DuelState.NONE) {
                refuseDuelEnCours(p1, p2);
                return;
            }
            duelState = DuelState.PREPARATION;
            player1 = p1;
            player2 = p2;
            equipement = choix;
            revanche = false;
        }

        savePlayerData(p1);
        savePlayerData(p2);
        plugin.saveTempData();

        if (prete != null && !vestiaire.preter(prete, List.of(p1, p2))) {
            // Rien n'a été vidé : l'arène est rendue tout de suite
            clearTempPlayerData(p1.getUniqueId());
            clearTempPlayerData(p2.getUniqueId());
            synchronized (verrou) {
                playerDataMap.clear();
                player1 = null;
                player2 = null;
                duelState = DuelState.NONE;
            }
            dire(p1, "pret.impossible");
            dire(p2, "pret.impossible");
            return;
        }
        if (prete != null) {
            String depart = plugin.texte("pret.depart").replace("{nom}", prete.nom());
            p1.sendMessage(depart);
            p2.sendMessage(depart);
        }

        for (Player p : List.of(p1, p2)) {
            p.setMetadata(EN_DUEL, new FixedMetadataValue(plugin, true));
            preparePlayerForDuel(p, prete != null);
        }

        if (!teleportToArena(p1, p2)) {
            plugin.getLogger().warning("[Duel] Téléportation vers l'arène refusée par un autre plugin, duel annulé.");
            dire(p1, "duel-teleport-denied");
            dire(p2, "duel-teleport-denied");
            endDuel(null, null);
            return;
        }
        prepareCountdown();

        plugin.getLogger().info("[Duel] Duel démarré entre " + p1.getName() + " et " + p2.getName() + ". État: PREPARATION.");
    }

    private void dire(Player player, String cle) {
        if (player != null && player.isOnline()) player.sendMessage(plugin.texte(cle));
    }

    private void preparePlayerForDuel(Player player, boolean prete) {
        if (player == null || !player.isOnline()) return;
        // Ni monture, ni joueur sur la tête : la téléportation serait refusée
        player.leaveVehicle();
        player.eject();
        player.closeDialog();
        retirerEffets(player, prete);
        player.setFoodLevel(20);
        player.setHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
        player.setFireTicks(0);
        setInvincibility(player, true);
        setMovementAndJump(player, 0f, false);
    }

    /**
     * Potions bues (durée limitée) : rendues à la fin du duel. Un effet sans fin vient d'un enchantement porté ou d'un autre plugin,
     * qui le remet lui-même : avec son propre équipement le joueur le garde, avec un équipement prêté il part aussi.
     */
    static void retirerEffets(Player player, boolean sansFin) {
        for (PotionEffect effect : player.getActivePotionEffects()) {
            if (sansFin || !effect.isInfinite() || effect.getType().equals(PotionEffectType.BLINDNESS)) {
                player.removePotionEffect(effect.getType());
            }
        }
    }

    /** Rend les potions bues avant le duel, avec les cœurs d'absorption qu'il en restait. */
    static void rendreEffets(Player player, PlayerData data) {
        if (data.effets().isEmpty()) return;
        double absorption = player.getAbsorptionAmount();
        player.addPotionEffects(data.effets());
        player.setAbsorptionAmount(Math.min(player.getAbsorptionAmount(), Math.max(absorption, data.absorption())));
    }

    private void setMovementAndJump(Player player, float walkSpeed, boolean canJump) {
        if (player == null || !player.isOnline()) return;
        player.setWalkSpeed(walkSpeed);
        if (!canJump) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, Integer.MAX_VALUE, SAUT_BLOQUE, false, false, false));
        } else {
            libererSaut(player);
        }
    }

    /** Retire le blocage du saut ; un bonus de saut qu'il recouvrait (enchantement, potion) revient. */
    static void libererSaut(Player player) {
        PotionEffect saut = player.getPotionEffect(PotionEffectType.JUMP_BOOST);
        if (saut != null && saut.getAmplifier() == SAUT_BLOQUE) {
            player.removePotionEffect(PotionEffectType.JUMP_BOOST);
            if (saut.getHiddenPotionEffect() != null) {
                player.addPotionEffect(saut.getHiddenPotionEffect());
            }
        }
    }

    public void setInvincibility(Player player, boolean invincible) {
        if (player != null && player.isOnline()) {
            player.setInvulnerable(invincible);
        }
    }

    private void savePlayerData(Player player) {
        if (player == null || !player.isOnline()) return;
        PlayerData data = PlayerData.de(player);
        playerDataMap.put(player.getUniqueId(), data);
        plugin.remember(player.getUniqueId(), data); // écrit sur disque par l'appelant, une fois pour les deux joueurs
    }

    private void clearTempPlayerData(UUID playerUUID) {
        if (playerUUID == null) return;
        plugin.forgetLocation(playerUUID);
    }

    private boolean teleportToArena(Player p1, Player p2) {
        Location pos1 = plugin.getConfig().getLocation("arena.pos1");
        Location pos2 = plugin.getConfig().getLocation("arena.pos2");

        plugin.getLogger().info("[Duel] Téléportation de " + (p1 != null ? p1.getName() : "N/A") + " vers pos1 (" + (pos1 != null && pos1.getWorld() != null ? pos1.getWorld().getName() : "Monde Invalide") + ") et "
            + (p2 != null ? p2.getName() : "N/A") + " vers pos2 (" + (pos2 != null && pos2.getWorld() != null ? pos2.getWorld().getName() : "Monde Invalide") + ").");

        return p1.teleport(pos1) && p2.teleport(pos2);
    }

    /** Monde de l'arène, ou null s'il n'est pas réglé ou pas chargé. */
    private World arenaWorld() {
        Location pos1 = plugin.getConfig().getLocation("arena.pos1");
        return pos1 == null ? null : pos1.getWorld();
    }

    /** Son de config « NOM [volume] [hauteur] » (valeurs de la charte quand elles manquent) ; null = muet. */
    Son son(String cle, String defaut, float volume, float hauteur) {
        String texte = plugin.getConfig().getString(cle, defaut);
        Son son = Son.lire(texte, volume, hauteur);
        if (son == null && !Son.muet(texte)) {
            plugin.getLogger().warning("Son invalide dans la config (" + cle + ") : " + texte);
        }
        return son;
    }

    private void startActionbarTask() {
        BukkitTask previous = actionbarTask;
        if (previous != null) {
            previous.cancel();
        }
        actionbarTask = new BukkitRunnable() {
            int timeLeft = plugin.getConfig().getInt("duel-duration-seconds", 300);

            @Override
            public void run() {
                if (duelState != DuelState.DUELING || player1 == null || !player1.isOnline() || player2 == null || !player2.isOnline()) {
                    this.cancel();
                    actionbarTask = null;
                    return;
                }

                Component actionbarMessage = Couleurs.composant(plugin.getMessages().getString("duel-actionbar-message")
                    .replace("{time}", String.valueOf(timeLeft)));

                if (player1.isOnline())
                    player1.sendActionBar(actionbarMessage);
                if (player2.isOnline())
                    player2.sendActionBar(actionbarMessage);

                if (--timeLeft < 0) {
                    plugin.getLogger().info("[Duel] Temps écoulé pour le duel.");
                    if (player1.isOnline())
                        titre(player1, plugin.getMessages().getString("time-out"), 10, 20, 10);
                    if (player2.isOnline())
                        titre(player2, plugin.getMessages().getString("time-out"), 10, 20, 10);
                    this.cancel();
                    actionbarTask = null;
                    endDuel(null, null);
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    // ignoreCancelled : un dégât annulé par une autre extension (zone sans PvP...) n'a pas eu lieu et ne doit pas terminer le duel
    @EventHandler(ignoreCancelled = true)
    public void onPlayerDamage(EntityDamageEvent event) {
        coup(event);
    }

    /** Relu en dernier : un enchantement ou un autre plugin a pu renforcer le coup après la première lecture. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDamageFinal(EntityDamageEvent event) {
        coup(event);
    }

    private void coup(EntityDamageEvent event) {
        // Cet événement passe pour tout dégât du serveur : sortie immédiate quand aucun duel n'est ouvert
        if (duelState == DuelState.NONE || !(event.getEntity() instanceof Player damagedPlayer)) {
            return;
        }

        boolean isPlayer1 = damagedPlayer.equals(player1);
        boolean isPlayer2 = damagedPlayer.equals(player2);

        if (isPlayer1 || isPlayer2) {
            if (duelState == DuelState.PREPARATION || duelState == DuelState.END) {
                event.setCancelled(true);
                return;
            }

            if (duelState == DuelState.DUELING) {
                if (damagedPlayer.isMarkedInvulnerable()) {
                    event.setCancelled(true);
                    return;
                }

                double newHealth = damagedPlayer.getHealth() - event.getFinalDamage();
                if (newHealth <= 0) {
                    event.setCancelled(true);
                    Player winner = isPlayer1 ? player2 : player1;
                    Player loser = damagedPlayer;
                    plugin.getLogger().info("[Duel] " + loser.getName() + " est censé mourir. Gagnant: " + (winner != null ? winner.getName() : "N/A"));
                    endDuel(winner, loser);
                }
            }
        }
    }

    /**
     * Un duelliste ne meurt jamais, même sans passer par un dégât (commande, autre plugin) : il garde ses objets, son EXP, et le duel est
     * perdu.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player mort = event.getPlayer();
        if (!seBat(mort)) {
            return;
        }
        event.setCancelled(true);
        event.setReviveHealth(mort.getAttribute(Attribute.MAX_HEALTH).getValue());
        if (duelState == DuelState.DUELING) {
            endDuel(mort.equals(player1) ? player2 : player1, mort);
        }
    }

    private void prepareCountdown() {
        new BukkitRunnable() {
            int countdown = plugin.getConfig().getInt("countdown-duration", 5);

            @Override
            public void run() {
                if (player1 == null || !player1.isOnline() || player2 == null || !player2.isOnline() || duelState != DuelState.PREPARATION) {
                    plugin.getLogger().warning("[Duel] Countdown interrompu (joueur déconnecté ou état incorrect: " + duelState + ").");
                    if (duelState == DuelState.PREPARATION) {
                        endDuel(null, null);
                    }
                    this.cancel();
                    return;
                }

                if (countdown == 0) {
                    duelState = DuelState.DUELING;
                    plugin.getLogger().info("[Duel] Countdown terminé. État: DUELING.");
                    String duelStartMsg = plugin.getMessages().getString("duel-start");
                    if (player1.isOnline()) player1.sendMessage(duelStartMsg);
                    if (player2.isOnline()) player2.sendMessage(duelStartMsg);

                    setInvincibility(player1, false);
                    setInvincibility(player2, false);

                    setMovementAndJump(player1, 0.2f, true);
                    setMovementAndJump(player2, 0.2f, true);

                    Son startSound = son("start-sound", "BLOCK_NOTE_BLOCK_PLING 0.6 2", 0.6f, 2.0f);
                    if (startSound != null) {
                        if (player1.isOnline()) startSound.jouer(player1);
                        if (player2.isOnline()) startSound.jouer(player2);
                    }

                    startActionbarTask();

                    BukkitTask previousTimeout = duelTimeoutTask;
                    if (previousTimeout != null) previousTimeout.cancel();
                    duelTimeoutTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (duelState == DuelState.DUELING) {
                            plugin.getLogger().info("[Duel] Duel timeout reached (programmé).");
                            if (player1 != null && player1.isOnline())
                                titre(player1, plugin.getMessages().getString("time-out"), 10, 20, 10);
                            if (player2 != null && player2.isOnline())
                                titre(player2, plugin.getMessages().getString("time-out"), 10, 20, 10);
                            endDuel(null, null);
                        }
                    }, plugin.getConfig().getLong("duel-duration-seconds", 300) * 20L);

                    this.cancel();
                    return;
                } else if (countdown <= 3) {
                    String countdownMessageKey = "countdown." + countdown;
                    String countdownMessage = plugin.getMessages().getString(countdownMessageKey, "&e" + countdown);

                    if (player1.isOnline()) titre(player1, countdownMessage, 5, 10, 5);
                    if (player2.isOnline()) titre(player2, countdownMessage, 5, 10, 5);

                    Son countdownSound = son("countdown-sound", "BLOCK_NOTE_BLOCK_HAT 0.5 1", 0.5f, 1.0f);
                    if (countdownSound != null) {
                        if (player1.isOnline()) countdownSound.jouer(player1);
                        if (player2.isOnline()) countdownSound.jouer(player2);
                    }
                }
                countdown--;
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    @EventHandler
    public void onPlayerCommandPreprocess(PlayerCommandPreprocessEvent event) {
        if (duelState == DuelState.NONE) {
            return;
        }
        Player player = event.getPlayer();
        if (player.equals(player1) || player.equals(player2)) {

            String message = event.getMessage();
            if (!message.startsWith("/")) return;

            String commandBase = message.substring(1).split(" ")[0].toLowerCase();
            List<String> allowedCommands = plugin.getConfig().getStringList("allowed-commands");
            boolean commandIsAllowed = false;
            for (String allowedCmdConfig : allowedCommands) {
                String cleanedAllowedCmd = (allowedCmdConfig.startsWith("/") ? allowedCmdConfig.substring(1) : allowedCmdConfig).toLowerCase();
                if (commandBase.equals(cleanedAllowedCmd)) {
                    commandIsAllowed = true;
                    break;
                }
            }

            if (!commandIsAllowed) {
                event.setCancelled(true);
                player.sendMessage(plugin.getMessages().getString("command-not-allowed-in-duel"));
            }
        }
    }

    @EventHandler
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        DuelState state = duelState;
        if (state != DuelState.PREPARATION && state != DuelState.DUELING) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.equals(player1) && !player.equals(player2)) {
            return;
        }

        plugin.getLogger().info("[Duel] PlayerChangedWorldEvent: " + player.getName() + ", État: " + duelState + ", De: " + event.getFrom().getName() + ", Vers: " + player.getWorld().getName());

        Location arenaPos1Location = plugin.getConfig().getLocation("arena.pos1");
        World arenaWorld = null;
        if (arenaPos1Location != null && arenaPos1Location.getWorld() != null) {
            arenaWorld = arenaPos1Location.getWorld();
        } else {
            plugin.getLogger().severe("[Duel] Impossible de déterminer le monde de l'arène (arena.pos1 non configurée ou monde non chargé) lors de PlayerChangedWorldEvent pour " + player.getName());
            if (duelState == DuelState.DUELING) {
                Player otherPlayer = player.equals(player1) ? player2 : player1;
                String changeWorldMsg = plugin.getMessages().getString("duel-world-change");
                if (player1 != null && player1.isOnline()) player1.sendMessage(changeWorldMsg);
                if (player2 != null && player2.isOnline()) player2.sendMessage(changeWorldMsg);
                endDuel(otherPlayer, player);
            }
            return;
        }

        String changeWorldMsg = plugin.getMessages().getString("duel-world-change");
        Player otherPlayer = player.equals(player1) ? player2 : player1;

        if (duelState == DuelState.PREPARATION) {
            if (player.getWorld().equals(arenaWorld)) {
                plugin.getLogger().info("[Duel] Joueur " + player.getName() + " téléporté dans le monde de l'arène (" + arenaWorld.getName() + ") pendant la PREPARATION. OK.");
            } else {
                plugin.getLogger().warning("[Duel] Joueur " + player.getName() + " a changé vers un monde INATTENDU (" + player.getWorld().getName() + ") pendant la PREPARATION. Le monde de l'arène est " + arenaWorld.getName() + ". Annulation du duel.");
                if (player1 != null && player1.isOnline()) player1.sendMessage(changeWorldMsg);
                if (player2 != null && player2.isOnline()) player2.sendMessage(changeWorldMsg);
                endDuel(otherPlayer, player);
            }
        } else if (duelState == DuelState.DUELING) {
            plugin.getLogger().info("[Duel] Joueur " + player.getName() + " a changé de monde (" + player.getWorld().getName() + ") pendant la phase DUELING. Annulation du duel.");
            if (player1 != null && player1.isOnline()) player1.sendMessage(changeWorldMsg);
            if (player2 != null && player2.isOnline()) player2.sendMessage(changeWorldMsg);
            endDuel(otherPlayer, player);
        }
    }

    public void endDuel(Player winner, Player loser) {
        endDuel(winner, loser, null);
    }

    /**
     * {@code leaving} : duelliste qui se déconnecte. Pendant PlayerQuitEvent il compte encore comme en ligne : il ne
     * reçoit ni titre ni effets de fin (invulnérabilité, vitesse nulle, saut bloqué, cécité), sa sauvegarde les
     * garderait. L'autre gagne par forfait.
     */
    private void endDuel(Player winner, Player loser, Player leaving) {
        DuelState previousState;
        synchronized (verrou) {
            // Un duel déjà en fin n'est pas terminé deux fois (deux fins en même temps : mort et temps écoulé, départ...)
            if (duelState == DuelState.NONE || duelState == DuelState.END) {
                return;
            }
            previousState = duelState;
            duelState = DuelState.END;
        }
        // Lue avant toute remise en état : c'est ce qui restait au gagnant à la fin du combat
        double vie = winner == null ? 0 : winner.getHealth();
        if (winner != null && loser != null) {
            plugin.compterVictoire(winner.getUniqueId(), loser.getUniqueId());
        }
        // Fini au combat, à la mort de l'un ou au bout du temps (temps écoulé : titre déjà affiché) ; pas après un départ
        revanche = previousState == DuelState.DUELING && leaving == null;
        plugin.getLogger().info("[Duel] endDuel appelé. Précédent état: " + previousState + ". Gagnant: " + (winner != null ? winner.getName() : "Aucun") + ", Perdant: " + (loser != null ? loser.getName() : "Aucun"));

        cancelTasks();

        if (winner != null && winner != leaving && winner.isOnline()) {
            titre(winner, plugin.getMessages().getString("you-won"), 10, 40, 10);
            setInvincibility(winner, true);
            setMovementAndJump(winner, 0f, false);

            try {
                Firework firework = winner.getWorld().spawn(winner.getLocation().add(0, 1, 0), Firework.class);
                FireworkMeta meta = firework.getFireworkMeta();
                meta.addEffect(FireworkEffect.builder()
                    .withColor(Color.GREEN, Color.LIME)
                    .withFade(Color.WHITE)
                    .with(FireworkEffect.Type.BALL_LARGE)
                    .trail(true)
                    .build());
                meta.setPower(0);
                firework.setFireworkMeta(meta);
            } catch (Exception e) {
                plugin.getLogger().warning("Erreur lors de la création du feu d'artifice: " + e.getMessage());
            }
        }

        if (loser != null && loser != leaving && loser.isOnline()) {
            titre(loser, plugin.getMessages().getString("you-lost"), 10, 40, 10);
            setInvincibility(loser, true);
            setMovementAndJump(loser, 0f, false);

            Son loseSound = son("lose-sound", "BLOCK_NOTE_BLOCK_BASS 0.35 0.6", 0.35f, 0.6f);
            if (loseSound != null) {
                loseSound.jouer(loser);
            }
            // la cécité ne dépend pas du son : un son mal écrit ne doit pas la supprimer
            int blindness = plugin.getConfig().getInt("lose-blindness-ticks", 80);
            if (blindness > 0) {
                loser.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, blindness, 0, false, false, false));
            }
        }

        if (winner != null && winner.isOnline()) {
            // Forfait : le perdant est parti (pendant son départ, il compte encore comme en ligne)
            boolean forfeit = loser == null || loser == leaving || !loser.isOnline();
            annoncerAutour(winner, plugin.texte(forfeit ? "duel-win-forfeit-broadcast" : "duel-win-broadcast")
                .replace("{winner}", winner.getName())
                .replace("{loser}", loser != null ? loser.getName() : plugin.texte("forfeit-absent-loser"))
                .replace("{coeurs}", Coeurs.ecrire(vie, plugin.texte("coeur"), plugin.texte("coeurs"))));
        }

        long teleportDelayTicks = plugin.getConfig().getLong("duel-end-teleport-delay-ticks", 60L);
        new BukkitRunnable() {
            @Override
            public void run() {
                Player localP1 = player1;
                Player localP2 = player2;

                // isConnected et non isOnline : un joueur reparti puis revenu pendant ces quelques secondes a une autre session
                boolean present1 = localP1 != null && localP1.isConnected();
                boolean present2 = localP2 != null && localP2.isConnected();
                if (present1) renvoyer(localP1);
                if (present2) renvoyer(localP2);

                if (present1 || present2) {
                    plugin.getLogger().info("[Duel] Joueurs restaurés après le duel.");
                }

                if (DuelManager.this.player1 == localP1) DuelManager.this.player1 = null;
                if (DuelManager.this.player2 == localP2) DuelManager.this.player2 = null;

                boolean reset;
                synchronized (verrou) {
                    playerDataMap.clear();
                    reset = duelState == DuelState.END && DuelManager.this.player1 == null && DuelManager.this.player2 == null;
                    if (reset) {
                        duelState = DuelState.NONE;
                    }
                }
                if (reset) {
                    plugin.getLogger().info("[Duel] État du duel réinitialisé à NONE.");
                    if (revanche && present1 && present2) {
                        plugin.defis().proposerRevanche(localP1, localP2, equipement);
                    }
                    plugin.defis().avancer();
                } else {
                    plugin.getLogger().info("[Duel] État du duel non réinitialisé à NONE car un autre duel pourrait être en cours ou les joueurs ne correspondent pas (p1: " + DuelManager.this.player1 + ", p2: " + DuelManager.this.player2 + "). État actuel: " + duelState);
                }
            }
        }.runTaskLater(plugin, teleportDelayTicks);
    }

    /**
     * Rend à un duelliste ce qu'il avait en entrant : inventaire mis de côté, position, vie, effets, puis ce qu'il a reçu entre-temps.
     * Serveur en cours d'arrêt : une téléportation vers un autre monde échouerait, il est replacé à sa prochaine connexion
     * (temp_data.yml).
     */
    private void renvoyer(Player player) {
        player.removeMetadata(EN_DUEL, plugin);
        essayer(player, () -> {
            if (vestiaire.porte(player)) {
                vestiaire.remettre(player);
            } else {
                vestiaire.reprendre(player, arenaWorld());
            }
        });
        if (!Bukkit.isStopping()) {
            essayer(player, () -> restorePlayerData(player));
        }
        essayer(player, () -> {
            setInvincibility(player, false);
            setMovementAndJump(player, 0.2f, true);
        });
        essayer(player, () -> vestiaire.donner(player));
    }

    /** Une étape du retour : une erreur ne retient ni les suivantes, ni l'autre duelliste, ni l'arène. */
    private void essayer(Player player, Runnable etape) {
        try {
            etape.run();
        } catch (RuntimeException e) {
            // Le fichier de prêt et temp_data.yml restent : ce qui manque est rendu à la prochaine connexion
            plugin.getLogger().log(Level.SEVERE, "[Duel] Retour de " + player.getName() + " incomplet, la suite à sa prochaine connexion", e);
        }
    }

    /** Résultat d'un duel : lu par les joueurs autour du gagnant, et eux seuls. */
    private void annoncerAutour(Player winner, String message) {
        double rayon = plugin.getConfig().getDouble("duel-win-broadcast-radius", 50.0);
        int lus = 0;
        for (Player proche : winner.getWorld().getPlayers()) {
            if (proche.getLocation().distanceSquared(winner.getLocation()) <= rayon * rayon) {
                proche.sendMessage(message);
                lus++;
            }
        }
        plugin.getLogger().info("[Duel] Résultat annoncé à " + lus + " joueur(s) autour de " + winner.getName() + " (rayon: " + rayon + ").");
    }

    private void cancelTasks() {
        BukkitTask timeout = duelTimeoutTask;
        duelTimeoutTask = null;
        if (timeout != null) {
            timeout.cancel();
        }
        BukkitTask actionbar = actionbarTask;
        actionbarTask = null;
        if (actionbar != null) {
            actionbar.cancel();
        }
    }

    /** Sous-titre seul (le titre reste vide), durées en ticks. */
    static void titre(Player player, String sousTitre, int apparition, int duree, int disparition) {
        player.showTitle(Title.title(Component.empty(), Couleurs.composant(sousTitre),
            Title.Times.times(Ticks.duration(apparition), Ticks.duration(duree), Ticks.duration(disparition))));
    }

    public void restorePlayerData(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }

        UUID playerUUID = player.getUniqueId();
        PlayerData data = playerDataMap.get(playerUUID);
        if (data == null) {
            data = plugin.saved(playerUUID);
            if (data != null) {
                plugin.getLogger().info("[Duel] Position restaurée depuis temp_data.yml pour " + player.getName());
            }
        }
        Location restoreLocation = data == null ? null : data.lieu();
        player.eject();

        if (restoreLocation != null) {
            player.teleport(restoreLocation);
        } else {
            World mainWorld = Bukkit.getWorlds().get(0);
            if (mainWorld != null) {
                player.teleport(mainWorld.getSpawnLocation());
                plugin.getLogger().warning("[Duel] Impossible de restaurer la position de " + player.getName() + ", téléporté au spawn du monde principal.");
            } else {
                plugin.getLogger().severe("[Duel] IMPOSSIBLE de restaurer " + player.getName() + ", aucun monde principal trouvé pour le spawn.");
            }
        }

        libererSaut(player);
        if (!equipement.equals(Defis.MIEN)) {
            // Les effets des objets prêtés (pommes dorées) restent dans l'arène
            retirerEffets(player, false);
        }
        if (player.hasPotionEffect(PotionEffectType.BLINDNESS)) {
            PotionEffect blindEffect = player.getPotionEffect(PotionEffectType.BLINDNESS);
            if (blindEffect != null && blindEffect.getDuration() <= 80 * 20 + 20) {
                player.removePotionEffect(PotionEffectType.BLINDNESS);
            }
        }
        if (data != null) {
            rendreEffets(player, data);
        }
        player.setHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
        player.setFoodLevel(20);
        player.setFireTicks(0);
        player.setWalkSpeed(0.2f);

        // Les données temporaires ne doivent plus impacter les reconnexions
        // après une restauration effective (fin de duel, arrêt plugin, etc.).
        clearTempPlayerData(playerUUID);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player disconnectedPlayer = event.getPlayer();
        disconnectedPlayer.removeMetadata(EN_DUEL, plugin);
        // Inventaire rendu d'abord, à tout moment du duel : le serveur enregistre le joueur juste après cet évènement
        if (seBat(disconnectedPlayer) && !vestiaire.porte(disconnectedPlayer)) {
            vestiaire.reprendre(disconnectedPlayer, arenaWorld());
        }
        vestiaire.depart(disconnectedPlayer);

        // Pas pendant la phase de fin (célébration) : le duel est déjà terminé, le rejouer annoncerait l'autre joueur vainqueur.
        // Le départ est rattrapé à la reconnexion (temp_data.yml).
        boolean running = duelState == DuelState.PREPARATION || duelState == DuelState.DUELING;
        if (running && (disconnectedPlayer.equals(player1) || disconnectedPlayer.equals(player2))) {
            plugin.getLogger().info("[Duel] Joueur " + disconnectedPlayer.getName() + " s'est déconnecté pendant un duel (état: " + duelState + ").");

            Player winner = null;
            if (disconnectedPlayer.equals(player1) && player2 != null && player2.isOnline()) {
                winner = player2;
            } else if (disconnectedPlayer.equals(player2) && player1 != null && player1.isOnline()) {
                winner = player1;
            }

            Player actualLoser = disconnectedPlayer;

            if (winner != null) {
                endDuel(winner, actualLoser, disconnectedPlayer);
            } else { // Si l'autre joueur aussi s'est déconnecté (très rare) ou si le duel est dans un état où on ne peut pas déterminer de gagnant.
                endDuel(null, null, disconnectedPlayer);
            }

            if (disconnectedPlayer.equals(player1)) {
                player1 = null;
            } else if (disconnectedPlayer.equals(player2)) {
                player2 = null;
            }
        }
    }

    public void forceEndAllDuels() {
        if (duelState != DuelState.NONE) {
            plugin.getLogger().info("[Duel] Forcing end of active duel (état: " + duelState + ") due to plugin disable.");

            Player p1Ref = player1;
            Player p2Ref = player2;

            if (p1Ref != null && p1Ref.isConnected()) {
                p1Ref.sendMessage(plugin.getMessages().getString("duel-interrupted"));
                renvoyer(p1Ref);
            }
            if (p2Ref != null && p2Ref.isConnected()) {
                p2Ref.sendMessage(plugin.getMessages().getString("duel-interrupted"));
                renvoyer(p2Ref);
            }

            cancelTasks();

            synchronized (verrou) {
                player1 = null;
                player2 = null;
                playerDataMap.clear();
                duelState = DuelState.NONE;
            }
            plugin.getLogger().info("[Duel] Duel forcé terminé et ressources nettoyées.");
        }
    }


    private enum DuelState {
        NONE,
        PREPARATION,
        DUELING,
        END
    }

    /** Ce qu'un joueur retrouve après son duel, quel que soit l'équipement : sa position et ses potions bues. */
    record PlayerData(Location lieu, Collection<PotionEffect> effets, double absorption) {

        static PlayerData de(Player player) {
            List<PotionEffect> effets = new ArrayList<>(player.getActivePotionEffects());
            effets.removeIf(PotionEffect::isInfinite);
            return new PlayerData(player.getLocation(), effets, player.getAbsorptionAmount());
        }
    }
}
