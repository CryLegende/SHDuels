<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHDuels

*Duels 1v1 sur invitation (/duel) dans une arène dédiée, avec son équipement ou un équipement prêté, et une file d'attente.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Duels 1v1 sur invitation (/duel) dans une arène dédiée, avec son équipement ou un équipement prêté, et une file d'attente.

`/duel <joueur>` ouvre une petite fenêtre qui demande l'équipement du duel : chacun le sien, ou un équipement prêté, le même
pour les deux. Le joueur défié accepte d'un clic, les deux partent pour l'arène, et retrouvent ensuite leur place, leurs potions
et leur inventaire. Un seul duel à la fois : les suivants attendent dans une file. Après le combat, un bouton propose la revanche.

Pendant le compte à rebours et les secondes qui suivent la fin, les deux joueurs sont cloués sur place et ne peuvent pas être blessés.
Pendant le combat, un joueur de l'extérieur ne peut pas les blesser. Celui dont la place d'avant n'existe plus revient au spawn du monde
principal.

Utilisé sur : **Opale**.

## Dépendances

Aucune obligatoire. Facultatives :

- **PlaceholderAPI** : refus d'un duel selon un placeholder (joueur en combat, dans un mini-jeu).
- **SHInventoryPages** : pages d'inventaire bloquées pendant un duel à équipement prêté, objets reçus rangés dans les autres pages.
- **ViaVersion** : choix de l'équipement dans le chat pour un client qui n'affiche pas les fenêtres.

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/duel <joueur>` | — | Ouvre la fenêtre du défi, ou accepte celui de ce joueur. | — |
| `/duel <joueur> <mien\|modèle>` | — | Défie sans la fenêtre : chacun son équipement (`mien`), ou un équipement prêté de `config.yml`. | — |
| `/duel` | — | Quitte la file d'attente de l'arène. | — |
| `/shduels pos1` | — | Définit la position de départ 1 de l'arène à l'endroit où l'on se trouve. | `shduels.admin.pos1` |
| `/shduels pos2` | — | Définit la position de départ 2 de l'arène. | `shduels.admin.pos2` |
| `/shduels end` | — | Met fin au duel en cours (la console peut l'utiliser). | `shduels.admin.end` |
| `/shduels reload` | — | Relit `config.yml` et `messages.yml`. En cas d'erreur YAML, l'ancienne configuration reste en place et le fichier fautif est indiqué. Un équipement prêté au nom refusé est nommé. | `shduels.admin.reload` |
| `/shduels status` | — | Affiche l'état du duel, les duellistes, la file d'attente et les positions de l'arène. | `shduels.admin.status` |

La forme `/duel admin <pos1|pos2|end|reload|status>` est aussi acceptée.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shduels.admin` | Toutes les sous-commandes de `/shduels`. | `op` |
| `shduels.admin.pos1` | `/shduels pos1`. | `op` |
| `shduels.admin.pos2` | `/shduels pos2`. | `op` |
| `shduels.admin.end` | `/shduels end`. | `op` |
| `shduels.admin.reload` | `/shduels reload`. | `op` |
| `shduels.admin.status` | `/shduels status`. | `op` |

## File d'attente

Un défi accepté pendant un duel attend son tour, dans l'ordre d'arrivée (section `file` : nombre de places, attente la plus longue,
secondes d'annonce). Chacun lit sa place, est prévenu avant de partir, et sort de la file avec `/duel`. Le duel est annulé, et
l'autre le sait, si l'un des deux part, accepte un autre défi, ou se trouve refusé (ci-dessous) au moment de partir.

## Équipement prêté

Les modèles sont dans la section `equipements` de `config.yml` : armure, main secondaire et objets, écrits
`nom_du_jeu [quantité] [enchantement:niveau ...]`. Le nom d'un modèle ne prend que des lettres minuscules sans accent, des chiffres, `-` et
`_`, ni espace ni point ; un autre est laissé de côté, la console et `/shduels reload` le disent. Les objets prêtés sont incassables et
marqués : ils ne se jettent pas, ne se rangent pas, et disparaissent hors d'un duel.

L'inventaire de chacun est écrit dans `prets/<uuid>.yml` avant d'être vidé, et rendu tel quel à la fin du duel, au départ du
joueur, à l'arrêt du serveur ou, après un arrêt brutal, à la connexion suivante. Le fichier n'est effacé que 30 secondes après le
retour ; une marque enregistrée avec le joueur dit si son inventaire lui a déjà été rendu, il ne l'est donc jamais deux fois. Ce
qu'un joueur reçoit pendant le duel (vote, quête, clé) est ajouté au fichier et donné à la fin.

Avec son propre équipement, perdre ne coûte ni objet ni EXP : la mort est annulée, rien ne se jette, un trident resté dans l'arène
revient à son propriétaire. Il reste l'usure du combat.

## Score entre deux joueurs

Chaque duel qui a un gagnant, forfait compris, compte pour la paire de joueurs. Le défi reçu et le message de la revanche donnent ce score
du point de vue de celui qui lit : « Vos duels : 3 victoires à 1 pour vous ». Tant qu'aucun des deux n'a battu l'autre, la ligne n'existe
pas. Les victoires sont dans `scores.yml`, écrit hors du fil principal ; deux joueurs sans duel gagné depuis `scores.oubli-jours` jours
repartent de zéro.

L'annonce d'une victoire dit aussi combien de cœurs il restait au gagnant ; celle d'un forfait ne le dit pas.

## Pour les autres plugins

Du compte à rebours à leur retour, les deux joueurs portent la métadonnée `shduels.active` : `player.hasMetadata("shduels.active")` dit
qu'un joueur est en duel, sans dépendance. Elle est retirée dans tous les cas : fin, forfait, départ, arrêt ou rechargement du plugin.

## Un défi reçu

Le défi arrive dans le chat, avec ses boutons. `duel-invitation-commands` (`config.yml`) lance en plus des commandes de la console,
pour ouvrir une fenêtre par exemple : `{cible}` celui qui reçoit, `{player}` celui qui défie, `{equipement}` l'équipement du duel.

La variable `%shduels_defis_par%` (PlaceholderAPI) donne ceux dont le joueur a un défi encore valable, `;Tom;tom;Lea;lea;` (vide sans défi) : une fenêtre y cherche `;Tom;` avant de proposer d'accepter.

## Refus

Un défi, son acceptation et le départ d'un duel qui attendait sont refusés si l'un des deux joueurs est mort, si un placeholder de
la liste `refus` de `config.yml` vaut l'une de ses `valeurs` (`%shcombat_en_combat%`, `%minijeu_role%`), ou s'il porte une
`metadonnee` posée par un autre plugin (`shparkour.active`). Les deux joueurs reçoivent le message `message` de `messages.yml`.
Sans PlaceholderAPI, ou placeholder non résolu : pas de refus.

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHDuels/
├── <a href="src/main/resources/config.yml">config.yml</a>
├── <a href="src/main/resources/messages.yml">messages.yml</a>
├── scores.yml <i>(victoires entre deux joueurs, écrit par le plugin)</i>
├── temp_data.yml <i>(places et potions d'avant le duel en cours, écrit par le plugin)</i>
└── prets/ <i>(inventaires mis de côté pendant un duel à équipement prêté)</i>
</pre>

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
