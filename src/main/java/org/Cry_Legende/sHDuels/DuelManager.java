package org.Cry_Legende.sHDuels;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.util.Ticks;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class DuelManager implements Listener {

    private final SHDuels plugin;
    // Les événements (dégâts, commandes, départs) arrivent de plusieurs fils et les tâches sur le fil principal :
    // l'état du duel est volatile et ses changements (début, fin) se décident sous ce verrou.
    private final Object verrou = new Object();
    private final Map<UUID, PlayerData> playerDataMap = new ConcurrentHashMap<>(); // Stocke les données des joueurs avant le duel
    private volatile DuelState duelState = DuelState.NONE;
    private volatile Player player1; // Participant 1
    private volatile Player player2; // Participant 2
    private volatile BukkitTask duelTimeoutTask; // Tâche pour la durée maximale du duel
    private volatile BukkitTask actionbarTask; // Tâche pour l'actionbar

    public DuelManager(SHDuels plugin) {
        this.plugin = plugin;
    }

    /** Vrai quand aucun duel n'est en préparation, en cours ou en fin. */
    public boolean isIdle() {
        return duelState == DuelState.NONE;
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

    public void startDuel(Player p1, Player p2) {
        if (duelState != DuelState.NONE) {
            refuseDuelEnCours(p1, p2);
            return;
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
        }

        savePlayerData(p1);
        savePlayerData(p2);
        plugin.saveTempData();

        preparePlayerForDuel(p1);
        preparePlayerForDuel(p2);

        teleportToArena(p1, p2);
        prepareCountdown();

        plugin.getLogger().info("[Duel] Duel démarré entre " + p1.getName() + " et " + p2.getName() + ". État: PREPARATION.");
    }

    private void preparePlayerForDuel(Player player) {
        if (player == null || !player.isOnline()) return;
        player.setFoodLevel(20);
        player.setHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
        player.setFireTicks(0);
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        setInvincibility(player, true);
        setMovementAndJump(player, 0f, false);
    }

    private void setMovementAndJump(Player player, float walkSpeed, boolean canJump) {
        if (player == null || !player.isOnline()) return;
        player.setWalkSpeed(walkSpeed);
        if (!canJump) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, Integer.MAX_VALUE, 128, false, false, false));
        } else {
            player.removePotionEffect(PotionEffectType.JUMP_BOOST);
        }
    }

    public void setInvincibility(Player player, boolean invincible) {
        if (player != null && player.isOnline()) {
            player.setInvulnerable(invincible);
        }
    }

    private void savePlayerData(Player player) {
        if (player == null || !player.isOnline()) return;
        Location where = player.getLocation().clone();
        playerDataMap.put(player.getUniqueId(), new PlayerData(where));
        plugin.rememberLocation(player.getUniqueId(), where); // écrit sur disque par l'appelant, une fois pour les deux joueurs
    }

    private void clearTempPlayerData(UUID playerUUID) {
        if (playerUUID == null) return;
        plugin.forgetLocation(playerUUID);
    }

    private void teleportToArena(Player p1, Player p2) {
        Location pos1 = plugin.getConfig().getLocation("arena.pos1");
        Location pos2 = plugin.getConfig().getLocation("arena.pos2");

        plugin.getLogger().info("[Duel] Téléportation de " + (p1 != null ? p1.getName() : "N/A") + " vers pos1 (" + (pos1 != null && pos1.getWorld() != null ? pos1.getWorld().getName() : "Monde Invalide") + ") et "
            + (p2 != null ? p2.getName() : "N/A") + " vers pos2 (" + (pos2 != null && pos2.getWorld() != null ? pos2.getWorld().getName() : "Monde Invalide") + ").");

        if (p1 != null && p1.isOnline() && pos1 != null) p1.teleport(pos1);
        if (p2 != null && p2.isOnline() && pos2 != null) p2.teleport(pos2);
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
     * garderait. Les annonces ne changent pas.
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

        if (winner != null && loser != null && winner.isOnline() && loser.isOnline()) {
            String broadcastMessage = plugin.getMessages().getString("duel-win-broadcast")
                .replace("{winner}", winner.getName())
                .replace("{loser}", loser.getName());

            Location arenaLocationForBroadcast = winner.getLocation();
            double broadcastRadius = plugin.getConfig().getDouble("duel-win-broadcast-radius", 50.0);
            int sentMessages = 0;

            for (Player onlinePlayer : arenaLocationForBroadcast.getWorld().getPlayers()) {
                if (onlinePlayer.getLocation().distanceSquared(arenaLocationForBroadcast) <= broadcastRadius * broadcastRadius) {
                    onlinePlayer.sendMessage(broadcastMessage);
                    sentMessages++;
                }
            }
            plugin.getLogger().info("[Duel] Annonce de victoire locale envoyée à " + sentMessages + " joueur(s) autour de " + winner.getName() + " (rayon: " + broadcastRadius + ").");

        } else if (winner != null && winner.isOnline() && (loser == null || !loser.isOnline())) {
            String forfeitMessage = plugin.getMessages().getString("duel-win-forfeit-broadcast")
                .replace("{winner}", winner.getName())
                .replace("{loser}", (loser != null ? loser.getName() : plugin.getMessages().getString("forfeit-absent-loser")));
            Bukkit.broadcast(Couleurs.composant(forfeitMessage)); // Forfait reste global pour l'instant
            plugin.getLogger().info("[Duel] Annonce de victoire par forfait (globale). Message: " + forfeitMessage);
        }

        long teleportDelayTicks = plugin.getConfig().getLong("duel-end-teleport-delay-ticks", 60L);
        new BukkitRunnable() {
            @Override
            public void run() {
                Player localP1 = player1;
                Player localP2 = player2;

                if (localP1 != null && localP1.isOnline()) {
                    restorePlayerData(localP1);
                    setInvincibility(localP1, false);
                    setMovementAndJump(localP1, 0.2f, true);
                }
                if (localP2 != null && localP2.isOnline()) {
                    restorePlayerData(localP2);
                    setInvincibility(localP2, false);
                    setMovementAndJump(localP2, 0.2f, true);
                }

                if ((localP1 != null && localP1.isOnline()) || (localP2 != null && localP2.isOnline())) {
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
                } else {
                    plugin.getLogger().info("[Duel] État du duel non réinitialisé à NONE car un autre duel pourrait être en cours ou les joueurs ne correspondent pas (p1: " + DuelManager.this.player1 + ", p2: " + DuelManager.this.player2 + "). État actuel: " + duelState);
                }
            }
        }.runTaskLater(plugin, teleportDelayTicks);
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
    private static void titre(Player player, String sousTitre, int apparition, int duree, int disparition) {
        player.showTitle(Title.title(Component.empty(), Couleurs.composant(sousTitre),
            Title.Times.times(Ticks.duration(apparition), Ticks.duration(duree), Ticks.duration(disparition))));
    }

    public void restorePlayerData(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }

        UUID playerUUID = player.getUniqueId();
        PlayerData data = playerDataMap.get(playerUUID);
        Location restoreLocation = null;

        if (data != null && data.getOriginalLocation() != null) {
            restoreLocation = data.getOriginalLocation();
        } else {
            Location locFromTemp = plugin.savedLocation(playerUUID);
            if (locFromTemp != null) {
                restoreLocation = locFromTemp;
                plugin.getLogger().info("[Duel] Position restaurée depuis temp_data.yml pour " + player.getName());
            }
        }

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

        player.setHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
        player.setFoodLevel(20);
        player.setFireTicks(0);
        if (player.hasPotionEffect(PotionEffectType.JUMP_BOOST)) {
            PotionEffect jumpEffect = player.getPotionEffect(PotionEffectType.JUMP_BOOST);
            if (jumpEffect != null && jumpEffect.getAmplifier() == 128) {
                player.removePotionEffect(PotionEffectType.JUMP_BOOST);
            }
        }
        if (player.hasPotionEffect(PotionEffectType.BLINDNESS)) {
            PotionEffect blindEffect = player.getPotionEffect(PotionEffectType.BLINDNESS);
            if (blindEffect != null && blindEffect.getDuration() <= 80 * 20 + 20) {
                player.removePotionEffect(PotionEffectType.BLINDNESS);
            }
        }
        player.setWalkSpeed(0.2f);

        // Les données temporaires ne doivent plus impacter les reconnexions
        // après une restauration effective (fin de duel, arrêt plugin, etc.).
        clearTempPlayerData(playerUUID);
    }

    /**
     * Mode réseau : un duelliste qui part vers un autre serveur ne doit pas emporter ses états de duel (vitesse nulle,
     * saut bloqué, invulnérabilité) : sa sauvegarde les reporterait sur l'autre serveur, où personne ne les retire.
     * Sur un serveur seul, la reconnexion les nettoie déjà, rien ne change.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDuelistLeaves(PlayerQuitEvent event) {
        if (duelState == DuelState.NONE || plugin.network() == null) return;
        Player leaving = event.getPlayer();
        if (!leaving.equals(player1) && !leaving.equals(player2)) return;
        leaving.setInvulnerable(false);
        leaving.setWalkSpeed(0.2f);
        leaving.removePotionEffect(PotionEffectType.JUMP_BOOST);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player disconnectedPlayer = event.getPlayer();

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

            if (p1Ref != null && p1Ref.isOnline()) {
                p1Ref.sendMessage(plugin.getMessages().getString("duel-interrupted"));
                restorePlayerData(p1Ref);
                setInvincibility(p1Ref, false);
                setMovementAndJump(p1Ref, 0.2f, true);
            }
            if (p2Ref != null && p2Ref.isOnline()) {
                p2Ref.sendMessage(plugin.getMessages().getString("duel-interrupted"));
                restorePlayerData(p2Ref);
                setInvincibility(p2Ref, false);
                setMovementAndJump(p2Ref, 0.2f, true);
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

    private static class PlayerData {
        private final Location originalLocation;

        public PlayerData(Location originalLocation) {
            this.originalLocation = originalLocation;
        }

        public Location getOriginalLocation() {
            return originalLocation;
        }
    }
}
